import io.github.amail80.dndcleaner.DNDCleanerPlugin;
import com.biglybt.pif.download.Download;
import com.biglybt.pif.torrent.Torrent;
import com.biglybt.core.util.ByteFormatter;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

/** Integration test: mock BiglyBT interfaces, drive doSweep against a real temp 'active' dir. */
public class PluginIT {
    static int passed=0, failed=0;
    static void check(String n, boolean c){ if(c){passed++;System.out.println("  PASS  "+n);} else {failed++;System.out.println("  FAIL  "+n);} }

    // generic proxy from method-name -> value supplier
    @SuppressWarnings("unchecked")
    static <T> T mock(Class<T> iface, Map<String,Object> map){
        return (T)Proxy.newProxyInstance(iface.getClassLoader(), new Class[]{iface}, (proxy,method,args)->{
            String k=method.getName();
            if(map.containsKey(k)) return map.get(k);
            Class<?> rt=method.getReturnType();
            if(rt==boolean.class) return false;
            if(rt==int.class) return 0;
            if(rt==long.class) return 0L;
            if(rt==String.class) return "";
            return null;
        });
    }
    static Object boolParam(boolean v){ try{ return mock(Class.forName("com.biglybt.pif.ui.config.BooleanParameter"), m("getValue",v)); }catch(Exception e){throw new RuntimeException(e);} }
    static Object intParam(int v){ try{ return mock(Class.forName("com.biglybt.pif.ui.config.IntParameter"), m("getValue",v)); }catch(Exception e){throw new RuntimeException(e);} }
    static Object strParam(String v){ try{ return mock(Class.forName("com.biglybt.pif.ui.config.StringParameter"), m("getValue",v)); }catch(Exception e){throw new RuntimeException(e);} }
    static Object infoParam(){ try{ return mock(Class.forName("com.biglybt.pif.ui.config.InfoParameter"), new HashMap<>()); }catch(Exception e){throw new RuntimeException(e);} }
    static Map<String,Object> m(String k,Object v){ Map<String,Object> x=new HashMap<>(); x.put(k,v); return x; }

    static byte[] hashBytes(byte fill){ byte[] b=new byte[20]; Arrays.fill(b,fill); return b; }

    static Download mockDownload(int state, boolean complete, byte[] hash, String name){
        Torrent tor = mock(Torrent.class, m("getHash", hash));
        Map<String,Object> dm = new HashMap<>();
        dm.put("getState", state);
        dm.put("isComplete", complete);       // covers isComplete() and isComplete(boolean)
        dm.put("getTorrent", tor);
        dm.put("getName", name);
        return mock(Download.class, dm);
    }

    static void writeBytes(File f,int n) throws IOException { f.getParentFile().mkdirs(); try(FileOutputStream o=new FileOutputStream(f)){o.write(new byte[n]);} }
    static void set(Object o,String field,Object v) throws Exception { Field f=o.getClass().getDeclaredField(field); f.setAccessible(true); f.set(o,v); }

    public static void main(String[] a) throws Exception {
        File active = Files.createTempDirectory("itactive").toFile();

        // hashes
        byte[] hA=hashBytes((byte)0xA1), hB=hashBytes((byte)0xB2), hC=hashBytes((byte)0xC3), hE=hashBytes((byte)0xE5);
        String HA=ByteFormatter.encodeString(hA), HB=ByteFormatter.encodeString(hB),
               HC=ByteFormatter.encodeString(hC), HE=ByteFormatter.encodeString(hE);
        String HORPH="0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F0F"; // not loaded

        // create dnd folders for all of them
        for(String h : new String[]{HA,HB,HC,HE,HORPH}) writeBytes(new File(new File(active,h),"dnd/data.bin"), 1024);
        // also a flat state file that MUST survive
        writeBytes(new File(active, HA+".dat"), 50);

        // downloads
        Download dStoppedComplete = mockDownload(Download.ST_STOPPED,     true,  hA, "stopped-complete");
        Download dDownloading     = mockDownload(Download.ST_DOWNLOADING, false, hB, "downloading");
        Download dSeeding         = mockDownload(Download.ST_SEEDING,     true,  hC, "seeding");
        Download dStoppedIncompl  = mockDownload(Download.ST_STOPPED,     false, hE, "stopped-incomplete");
        Download[] dls = { dStoppedComplete, dDownloading, dSeeding, dStoppedIncompl };

        Object dmgr = mock(Class.forName("com.biglybt.pif.download.DownloadManager"), m("getDownloads", dls));
        Object pi   = mock(Class.forName("com.biglybt.pif.PluginInterface"), m("getDownloadManager", dmgr));
        Object cfg  = mock(Class.forName("com.biglybt.pif.PluginConfig"), new HashMap<>());
        Object chan = mock(Class.forName("com.biglybt.pif.logging.LoggerChannel"), new HashMap<>());

        DNDCleanerPlugin plugin = new DNDCleanerPlugin();
        set(plugin,"plugin_interface",pi);
        set(plugin,"config",cfg);
        set(plugin,"channel",chan);
        set(plugin,"enabled",boolParam(true));
        set(plugin,"clean_on_stop",boolParam(true));
        set(plugin,"scan_interval",intParam(60));
        set(plugin,"settle_seconds",intParam(0));            // 0 => isStable always true
        set(plugin,"only_complete",boolParam(true));
        set(plugin,"clean_while_running",boolParam(false));  // seeding NOT cleaned
        set(plugin,"remove_empty_parent",boolParam(true));
        set(plugin,"dry_run",boolParam(false));
        set(plugin,"custom_path",strParam(active.getAbsolutePath()));  // point at temp active
        set(plugin,"stats_info",infoParam());

        // run a manual sweep
        Method doSweep = DNDCleanerPlugin.class.getDeclaredMethod("doSweep", boolean.class);
        doSweep.setAccessible(true);
        doSweep.invoke(plugin, true);


        check("stopped+complete CLEANED",      !new File(new File(active,HA),"dnd").exists());
        check("downloading NOT touched",        new File(new File(active,HB),"dnd").exists());
        check("seeding NOT touched (opt-in off)",new File(new File(active,HC),"dnd").exists());
        check("stopped+incomplete NOT touched (only_complete)", new File(new File(active,HE),"dnd").exists());
        check("orphan CLEANED",                !new File(new File(active,HORPH),"dnd").exists());
        check("flat .dat state file SURVIVES",  new File(active, HA+".dat").exists());
        check("empty parent of cleaned removed",!new File(active,HA).exists());

        // now flip clean_while_running = true and sweep again -> seeding should be cleaned
        set(plugin,"clean_while_running",boolParam(true));
        doSweep.invoke(plugin, true);
        check("seeding CLEANED after opt-in",  !new File(new File(active,HC),"dnd").exists());

        System.out.println("\nRESULT: "+passed+" passed, "+failed+" failed");
        deleteRec(active);
        if(failed>0) System.exit(1);
    }
    static void deleteRec(File f){ if(f.isDirectory()){File[] k=f.listFiles(); if(k!=null) for(File c:k) deleteRec(c);} f.delete(); }
}
