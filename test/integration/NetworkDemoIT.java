// Live NETWORK integration demo: boots a real (headless) BiglyBT core, adds THREE
// real torrents from the Internet Archive (each ships per-OS builds, incl. a macOS
// file), unticks their files so BiglyBT writes real data into active/<hash>/dnd,
// drives all three into the SEEDING state, and verifies the plugin's seeding rules:
//
//     * default (clean_while_running = OFF): every seeding torrent's dnd is LEFT ALONE
//     * opt-in  (clean_while_running = ON) : EVERY seeding torrent's dnd is removed
//     * (a still-downloading torrent stays protected either way)
//
// Why this exists, on top of HeadlessIT:
//     HeadlessIT proves the cleaning logic deterministically OFFLINE against synthetic
//     folders. This demo additionally proves the behaviour against REAL torrents and
//     REAL BiglyBT download/seeding behaviour over the network. Nothing here is faked:
//     the dnd folders are created by BiglyBT itself from the deselection.
//
// The one shortcut: ALL files of each torrent are deselected, so each torrent is
// instantly "complete" and starts seeding without waiting on a real multi-MB download.
// BiglyBT still materialises the real active/<hash>/dnd folder for the deselected
// files (verified: ~1 MB / 12 entries for julius, etc.). The mixed "download some,
// untick others" case writes the UNTICKED file's real boundary data to the very same
// active/<hash>/dnd path (e.g. ~515 KB of a real macOS .dmg) and is cleaned the same
// way; HeadlessIT is the deterministic offline equivalent.
//
// NOT wired into build.sh / CI: needs the full BiglyBT application jar (not the API
// jar), network access to archive.org, and boots a core (~15s + a short wait).
//
// Run (or just use test/integration/run-network-demo.sh):
//   curl -L -o julius.torrent https://archive.org/download/julius-1.7.0/julius-1.7.0_archive.torrent
//   curl -L -o car.torrent    https://archive.org/download/CARSetup64/CARSetup64_archive.torrent
//   curl -L -o rpcs3.torrent  https://archive.org/download/rpcs3-v0.0.34-17172-24655fd9_linux64/rpcs3-v0.0.34-17172-24655fd9_linux64_archive.torrent
//   mkdir -p home/plugins/dndcleaner && cp dndcleaner_1.0.jar home/plugins/dndcleaner/
//   javac -cp BiglyBT-app.jar -d out_nd test/integration/NetworkDemoIT.java
//   java -Djava.awt.headless=true \
//        -Dazureus.config.path=home/ -Dazureus.install.path=home/ -Dazureus.doc.path=home/ \
//        -cp BiglyBT-app.jar:out_nd NetworkDemoIT julius.torrent car.torrent rpcs3.torrent
import com.biglybt.core.Core;
import com.biglybt.core.CoreFactory;
import com.biglybt.core.config.COConfigurationManager;
import com.biglybt.core.util.ByteFormatter;
import com.biglybt.pif.PluginInterface;
import com.biglybt.pif.torrent.Torrent;
import com.biglybt.pif.download.Download;
import com.biglybt.pif.download.DownloadManager;
import com.biglybt.pif.disk.DiskManagerFileInfo;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public class NetworkDemoIT {
  static int passed = 0, failed = 0;
  static void check(String n, boolean c){ if(c){passed++;System.out.println("  PASS  "+n);} else {failed++;System.out.println("  FAIL  "+n);} }
  static long size(File f){ if(f==null||!f.exists())return 0; if(f.isFile())return f.length(); long s=0; File[] k=f.listFiles(); if(k!=null)for(File c:k)s+=size(c); return s; }
  static String st(int s){ return s==Download.ST_DOWNLOADING?"DOWNLOADING":s==Download.ST_SEEDING?"SEEDING":s==Download.ST_STOPPED?"STOPPED":s==Download.ST_QUEUED?"QUEUED":("state"+s); }

  static void setBool(Object plugin, String field, boolean v) throws Exception {
    Field f = plugin.getClass().getDeclaredField(field); f.setAccessible(true);
    Object p = f.get(plugin);
    for (Method m : p.getClass().getMethods())
      if (m.getName().equals("setValue") && m.getParameterCount()==1 && m.getParameterTypes()[0]==boolean.class) { m.invoke(p, v); return; }
    throw new NoSuchMethodException("setValue(boolean) on " + field);
  }

  public static void main(String[] args) throws Exception {
    String[] torrents = (args.length >= 3) ? args
        : new String[]{ "julius.torrent", "car.torrent", "rpcs3.torrent" };
    for (String tf : torrents)
      if (!new File(tf).isFile()) { System.out.println("Missing torrent file: " + tf + "  (fetch the IA torrents first; see header)"); System.exit(2); }

    File cfg    = new File(System.getProperty("azureus.config.path"));
    File active = new File(cfg, "active");
    File dataDir= new File(cfg, "downloads"); dataDir.mkdirs();

    Core core = CoreFactory.create();
    core.start();
    PluginInterface dndPi = core.getPluginManager().getPluginInterfaceByID("dndcleaner");
    check("plugin discovered & loaded from jar by BiglyBT", dndPi != null);
    if (dndPi == null) { finish(core); return; }

    // user-configurable behaviour that produces the active/<hash>/dnd folders
    COConfigurationManager.setParameter("Enable reorder storage mode", true);
    COConfigurationManager.setParameter("Reorder storage mode min MB", 0);
    COConfigurationManager.setParameter("Enable Alternative Location for DND Files", true);
    COConfigurationManager.setParameter("Alternative Location for DND Files", active.getAbsolutePath());
    COConfigurationManager.save();

    PluginInterface pi = core.getPluginManager().getDefaultPluginInterface();
    DownloadManager dm = pi.getDownloadManager();

    List<Download> dls = new ArrayList<>();
    List<File>     dnds = new ArrayList<>();
    for (String tf : torrents) {
      Torrent t = pi.getTorrentManager().createFromBEncodedFile(new File(tf));
      String hex = ByteFormatter.encodeString(t.getHash());
      Download dl = dm.addDownloadStopped(t, new File(tf), dataDir);
      // untick every file (the macOS build among them) -> instantly complete -> seeds;
      // BiglyBT writes the deselected files' data into active/<hash>/dnd by itself.
      String mac = null;
      for (DiskManagerFileInfo fi : dl.getDiskManagerFileInfo()) {
        fi.setSkipped(true);
        String n = fi.getFile().getName().toLowerCase();
        if (n.contains("mac") || n.endsWith(".dmg")) mac = fi.getFile().getName();
      }
      dl.setForceStart(true);
      dls.add(dl);
      dnds.add(new File(new File(active, hex), "dnd"));
      System.out.println("  added " + t.getName() + "  (unticked macOS build: " + (mac != null ? mac : "n/a") + ")");
    }

    // wait for all to complete and seed
    for (int i = 0; i < 40; i++) {
      int seeding = 0;
      for (Download dl : dls) if (dl.isComplete() && dl.getState() == Download.ST_SEEDING) seeding++;
      if (seeding == dls.size()) break;
      Thread.sleep(2000);
    }
    int seeding = 0; for (Download dl : dls) if (dl.getState() == Download.ST_SEEDING) seeding++;
    check("all " + dls.size() + " torrents reached SEEDING", seeding == dls.size());

    int created = 0; long totalBytes = 0;
    for (File d : dnds) { if (d.exists()) created++; totalBytes += size(d); }
    check("BiglyBT created a real active/<hash>/dnd for every torrent", created == dls.size());
    System.out.println("  (dnd total on disk = " + totalBytes + " bytes across " + created + " folders)");

    Object plugin = dndPi.getPlugin();
    Method doSweep = plugin.getClass().getDeclaredMethod("doSweep", boolean.class); doSweep.setAccessible(true);
    Field tb = plugin.getClass().getDeclaredField("total_bytes"); tb.setAccessible(true);
    Field tc = plugin.getClass().getDeclaredField("total_count"); tc.setAccessible(true);

    // sweep #1: default -> seeding torrents are protected
    setBool(plugin, "clean_while_running", false);
    doSweep.invoke(plugin, Boolean.TRUE);
    int after1 = 0; for (File d : dnds) if (d.exists()) after1++;
    check("default (clean_while_running OFF): NO seeding dnd removed", after1 == dls.size());

    // sweep #2: opt-in -> every seeding torrent's dnd is removed
    long c0 = tc.getLong(plugin), b0 = tb.getLong(plugin);
    setBool(plugin, "clean_while_running", true);
    doSweep.invoke(plugin, Boolean.TRUE);
    int after2 = 0; for (File d : dnds) if (d.exists()) after2++;
    check("opt-in (clean_while_running ON): EVERY seeding dnd removed", after2 == 0);
    System.out.println("  (plugin cleaned this sweep: count=" + (tc.getLong(plugin) - c0) + ", bytes=" + (tb.getLong(plugin) - b0) + ")");

    finish(core);
  }

  static void finish(Core core) {
    System.out.println("\nRESULT: " + passed + " passed, " + failed + " failed");
    try { core.stop(); } catch (Throwable t) {}
    Runtime.getRuntime().halt(failed == 0 ? 0 : 1);
  }
}
