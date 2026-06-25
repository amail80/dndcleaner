// Live-runtime integration test: boots a real (headless) BiglyBT core, loads the
// packaged plugin jar through BiglyBT's own plugin loader, and verifies real
// cleaning behaviour against a real active/<hash>/dnd folder on disk.
//
// Unlike the unit/integration suites (which mock the BiglyBT API), this exercises
// the genuine runtime. It is NOT wired into build.sh because it needs the full
// BiglyBT application jar (not the API jar) and boots a core (~15s + a short wait).
//
// Run:
//   mkdir -p home/plugins/dndcleaner && cp dndcleaner_1.0.jar home/plugins/dndcleaner/
//   javac -cp BiglyBT-app.jar -d out_it test/integration/HeadlessIT.java
//   java -Djava.awt.headless=true \
//        -Dazureus.config.path=home/ -Dazureus.install.path=home/ -Dazureus.doc.path=home/ \
//        -cp BiglyBT-app.jar:out_it HeadlessIT
import com.biglybt.core.Core;
import com.biglybt.core.CoreFactory;
import com.biglybt.pif.PluginInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

public class HeadlessIT {
  static int passed = 0, failed = 0;
  static void check(String n, boolean c){ if(c){passed++;System.out.println("  PASS  "+n);} else {failed++;System.out.println("  FAIL  "+n);} }
  static void write(File f, int n) throws Exception { f.getParentFile().mkdirs(); try (FileOutputStream o=new FileOutputStream(f)){o.write(new byte[n]);} }

  public static void main(String[] args) throws Exception {
    Core core = CoreFactory.create();
    core.start();
    PluginInterface pi = core.getPluginManager().getPluginInterfaceByID("dndcleaner");
    check("plugin discovered & loaded from jar by BiglyBT", pi != null);
    if (pi == null) { finish(core); return; }
    check("plugin metadata from plugin.properties", "dndcleaner".equals(pi.getPluginID()) && "1.0".equals(pi.getPluginVersion()));
    Object plugin = pi.getPlugin();
    check("plugin instance is our class", "io.github.amail80.dndcleaner.DNDCleanerPlugin".equals(plugin.getClass().getName()));

    File active = new File(new File(System.getProperty("azureus.config.path")), "active");

    // --- manual sweep against a real dnd folder, real state files alongside ---
    String H1 = "ABCDEF0123456789ABCDEF0123456789ABCDEF01";
    File dnd1 = new File(new File(active, H1), "dnd");
    write(new File(dnd1, "boundary.dat"), 123456);
    write(new File(active, H1 + ".dat"), 10);
    write(new File(active, H1 + ".dat.bak"), 10);
    Method doSweep = plugin.getClass().getDeclaredMethod("doSweep", boolean.class); doSweep.setAccessible(true);
    doSweep.invoke(plugin, Boolean.TRUE);
    check("manual sweep removed real dnd folder", !dnd1.exists());
    check("manual sweep preserved <hash>.dat",     new File(active, H1 + ".dat").exists());
    check("manual sweep preserved <hash>.dat.bak", new File(active, H1 + ".dat.bak").exists());
    check("manual sweep removed now-empty <hash> dir", !new File(active, H1).exists());

    // --- autonomous: the plugin's OWN scheduler cleans an orphan (kick to 2s to keep it quick) ---
    Field sf = plugin.getClass().getDeclaredField("scan_interval"); sf.setAccessible(true);
    Object scanParam = sf.get(plugin);
    for (Method m : scanParam.getClass().getMethods())
      if (m.getName().equals("setValue") && m.getParameterCount()==1 && m.getParameterTypes()[0]==int.class) { m.invoke(scanParam, 2); break; }
    Method sns = plugin.getClass().getDeclaredMethod("scheduleNextScan"); sns.setAccessible(true); sns.invoke(plugin); // arm a 2s scan now

    String H2 = "0123456789ABCDEF0123456789ABCDEF01234567";
    File dnd2 = new File(new File(active, H2), "dnd");
    write(new File(dnd2, "x.dat"), 5000);
    long old = System.currentTimeMillis() - 60000;
    new File(dnd2, "x.dat").setLastModified(old); dnd2.setLastModified(old); new File(active, H2).setLastModified(old);
    boolean cleaned = false;
    for (int i = 0; i < 30 && !cleaned; i++) { if (!dnd2.exists()) cleaned = true; else Thread.sleep(500); }
    check("plugin's own scheduled scan cleaned the orphan (no manual trigger)", cleaned);

    finish(core);
  }
  static void finish(Core core){
    System.out.println("\nRESULT: " + passed + " passed, " + failed + " failed");
    try { core.stop(); } catch (Throwable t) {}
    Runtime.getRuntime().halt(failed > 0 ? 1 : 0);
  }
}
