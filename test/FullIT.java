import io.github.amail80.dndcleaner.DNDCleanerPlugin;
import com.biglybt.pif.download.Download;
import com.biglybt.pif.torrent.Torrent;
import com.biglybt.core.util.ByteFormatter;
import java.io.*; import java.lang.reflect.*; import java.nio.file.*; import java.util.*;

public class FullIT {
  static int passed=0, failed=0;
  static void check(String n, boolean c){ if(c){passed++;System.out.println("  PASS  "+n);} else {failed++;System.out.println("  FAIL  "+n);} }

  @SuppressWarnings("unchecked")
  static <T> T mock(Class<T> iface, Map<String,Object> map){
    return (T)Proxy.newProxyInstance(iface.getClassLoader(), new Class[]{iface}, (p,m,a)->{
      String k=m.getName(); if(map.containsKey(k)) return map.get(k);
      Class<?> rt=m.getReturnType();
      if(rt==boolean.class)return false; if(rt==int.class)return 0; if(rt==long.class)return 0L; if(rt==String.class)return ""; return null;
    });
  }
  static Map<String,Object> m1(String k,Object v){Map<String,Object> x=new HashMap<>();x.put(k,v);return x;}
  static Object bp(boolean v){try{return mock(Class.forName("com.biglybt.pif.ui.config.BooleanParameter"),m1("getValue",v));}catch(Exception e){throw new RuntimeException(e);}}
  static Object ip(int v){try{return mock(Class.forName("com.biglybt.pif.ui.config.IntParameter"),m1("getValue",v));}catch(Exception e){throw new RuntimeException(e);}}
  static Object sp(String v){try{return mock(Class.forName("com.biglybt.pif.ui.config.StringParameter"),m1("getValue",v));}catch(Exception e){throw new RuntimeException(e);}}
  static Object infop(){try{return mock(Class.forName("com.biglybt.pif.ui.config.InfoParameter"),new HashMap<>());}catch(Exception e){throw new RuntimeException(e);}}
  static void set(Object o,String f,Object v) throws Exception {Field fd=o.getClass().getDeclaredField(f);fd.setAccessible(true);fd.set(o,v);}
  static long getL(Object o,String f) throws Exception {Field fd=o.getClass().getDeclaredField(f);fd.setAccessible(true);return fd.getLong(o);}
  static byte[] hb(byte fill){byte[] b=new byte[20];Arrays.fill(b,fill);return b;}
  static Download dl(int state, boolean complete, byte[] hash, String name){
    Torrent tor=mock(Torrent.class,m1("getHash",hash));
    Map<String,Object> d=new HashMap<>(); d.put("getState",state); d.put("isComplete",complete); d.put("getTorrent",tor); d.put("getName",name);
    return mock(Download.class,d);
  }
  static void wb(File f,int n) throws IOException {f.getParentFile().mkdirs();try(FileOutputStream o=new FileOutputStream(f)){o.write(new byte[n]);}}
  static void ageTree(File f,long t){ if(f.isDirectory()){File[] k=f.listFiles(); if(k!=null) for(File c:k) ageTree(c,t);} f.setLastModified(t); }

  static DNDCleanerPlugin newPlugin(File active, int settleSec, boolean onlyComplete, boolean cleanRunning, boolean rmParent, boolean dry) throws Exception {
    Object cfg=mock(Class.forName("com.biglybt.pif.PluginConfig"),new HashMap<>());
    Object chan=mock(Class.forName("com.biglybt.pif.logging.LoggerChannel"),new HashMap<>());
    DNDCleanerPlugin pl=new DNDCleanerPlugin();
    set(pl,"config",cfg); set(pl,"channel",chan);
    set(pl,"enabled",bp(true)); set(pl,"clean_on_stop",bp(true));
    set(pl,"scan_interval",ip(60)); set(pl,"settle_seconds",ip(settleSec));
    set(pl,"only_complete",bp(onlyComplete)); set(pl,"clean_while_running",bp(cleanRunning));
    set(pl,"remove_empty_parent",bp(rmParent)); set(pl,"dry_run",bp(dry));
    set(pl,"custom_path",sp(active.getAbsolutePath())); set(pl,"stats_info",infop());
    return pl;
  }
  static void setDownloads(DNDCleanerPlugin pl, Download[] dls) throws Exception {
    Object dmgr=mock(Class.forName("com.biglybt.pif.download.DownloadManager"),m1("getDownloads",dls));
    Object pi=mock(Class.forName("com.biglybt.pif.PluginInterface"),m1("getDownloadManager",dmgr));
    set(pl,"plugin_interface",pi);
  }
  static boolean eligible(DNDCleanerPlugin pl, Download d) throws Exception {
    Method me=DNDCleanerPlugin.class.getDeclaredMethod("eligible",Download.class); me.setAccessible(true);
    return (Boolean)me.invoke(pl,d);
  }
  static void sweep(DNDCleanerPlugin pl, boolean manual) throws Exception {
    Method ms=DNDCleanerPlugin.class.getDeclaredMethod("doSweep",boolean.class); ms.setAccessible(true); ms.invoke(pl,manual);
  }

  // ---- full-lifecycle mocks (real Proxy implementations of the BiglyBT plugin API) ----
  static Class<?> cls(String n){ try{return Class.forName(n);}catch(Exception e){throw new RuntimeException(e);} }
  static Object getF(Object o,String f) throws Exception { Field fd=o.getClass().getDeclaredField(f); fd.setAccessible(true); return fd.get(o); }
  static Object mockAction(){ return mock(cls("com.biglybt.pif.ui.config.ActionParameter"), new HashMap<>()); }
  static Object mockModel(){
    return Proxy.newProxyInstance(DNDCleanerPlugin.class.getClassLoader(),
      new Class[]{cls("com.biglybt.pif.ui.model.BasicPluginConfigModel")}, (p,m,a)->{
        String n=m.getName();
        if(n.equals("addBooleanParameter2")) return bp(((Boolean)a[2]).booleanValue());
        if(n.equals("addIntParameter2"))     return ip(((Integer)a[2]).intValue());
        if(n.equals("addStringParameter2"))  return sp((String)a[2]);
        if(n.equals("addInfoParameter2"))    return infop();
        if(n.equals("addActionParameter2"))  return mockAction();
        return null; // createGroup / destroy / ...
      });
  }
  static Object mockLogger(){
    final Object ch = mock(cls("com.biglybt.pif.logging.LoggerChannel"), new HashMap<>());
    return Proxy.newProxyInstance(DNDCleanerPlugin.class.getClassLoader(),
      new Class[]{cls("com.biglybt.pif.logging.Logger")}, (p,m,a)-> m.getName().equals("getChannel")?ch:null);
  }
  static Object mockUI(final boolean throwOnCreate){
    final Object model=mockModel();
    return Proxy.newProxyInstance(DNDCleanerPlugin.class.getClassLoader(),
      new Class[]{cls("com.biglybt.pif.ui.UIManager")}, (p,m,a)->{
        if(m.getName().equals("createBasicPluginConfigModel")){ if(throwOnCreate) throw new RuntimeException("no UI"); return model; }
        return null;
      });
  }
  static Object mockPI(final boolean uiThrows, final Download[] dls){
    final Object logger=mockLogger();
    final Object cfg=mock(cls("com.biglybt.pif.PluginConfig"), new HashMap<>());
    final Object ui=mockUI(uiThrows);
    final Object dm=mock(cls("com.biglybt.pif.download.DownloadManager"), m1("getDownloads", dls));
    return Proxy.newProxyInstance(DNDCleanerPlugin.class.getClassLoader(),
      new Class[]{cls("com.biglybt.pif.PluginInterface")}, (p,m,a)->{
        switch(m.getName()){
          case "getLogger": return logger;
          case "getPluginconfig": return cfg;
          case "getUIManager": return ui;
          case "getDownloadManager": return dm;
          default: return null;
        }
      });
  }

  public static void main(String[] a) throws Exception {
    // ---------- eligible() across ALL states ----------
    File t0=Files.createTempDirectory("e").toFile();
    DNDCleanerPlugin pe=newPlugin(t0,0,true,false,true,false);
    int[] states={Download.ST_WAITING,Download.ST_PREPARING,Download.ST_READY,Download.ST_DOWNLOADING,
                  Download.ST_SEEDING,Download.ST_STOPPING,Download.ST_STOPPED,Download.ST_ERROR,Download.ST_QUEUED};
    byte[] hx=hb((byte)0x11);
    check("eligible STOPPED(complete)",   eligible(pe, dl(Download.ST_STOPPED,true,hx,"s")));
    check("eligible QUEUED(complete)",    eligible(pe, dl(Download.ST_QUEUED,true,hx,"q")));
    check("eligible ERROR(complete)",     eligible(pe, dl(Download.ST_ERROR,true,hx,"e")));
    check("NOT eligible DOWNLOADING",    !eligible(pe, dl(Download.ST_DOWNLOADING,false,hx,"d")));
    check("NOT eligible READY",          !eligible(pe, dl(Download.ST_READY,false,hx,"r")));
    check("NOT eligible PREPARING",      !eligible(pe, dl(Download.ST_PREPARING,false,hx,"p")));
    check("NOT eligible STOPPING",       !eligible(pe, dl(Download.ST_STOPPING,true,hx,"st")));
    check("NOT eligible WAITING",        !eligible(pe, dl(Download.ST_WAITING,false,hx,"w")));
    check("SEEDING blocked (opt-in off)",!eligible(pe, dl(Download.ST_SEEDING,true,hx,"se")));
    // only_complete gating
    check("STOPPED incomplete blocked (only_complete)", !eligible(pe, dl(Download.ST_STOPPED,false,hx,"si")));
    // seeding allowed with opt-in
    DNDCleanerPlugin peR=newPlugin(t0,0,true,true,true,false);
    check("SEEDING allowed (opt-in on)",  eligible(peR, dl(Download.ST_SEEDING,true,hx,"se2")));
    // only_complete OFF -> stopped incomplete becomes eligible
    DNDCleanerPlugin peN=newPlugin(t0,0,false,false,true,false);
    check("STOPPED incomplete eligible when only_complete OFF", eligible(peN, dl(Download.ST_STOPPED,false,hx,"si2")));
    // null-params path: every config param unset -> val() must fall back to safe defaults
    DNDCleanerPlugin pNull=new DNDCleanerPlugin(); // all parameter fields null
    check("null-params STOPPED+complete eligible (defaults)",        eligible(pNull, dl(Download.ST_STOPPED,true,hx,"n1")));
    check("null-params incomplete blocked (only_complete def true)", !eligible(pNull, dl(Download.ST_STOPPED,false,hx,"n2")));
    check("null-params SEEDING blocked (clean_while def false)",     !eligible(pNull, dl(Download.ST_SEEDING,true,hx,"n3")));
    check("null-params DOWNLOADING blocked",                         !eligible(pNull, dl(Download.ST_DOWNLOADING,false,hx,"n4")));

    // ---------- record(): success / partial / dry ----------
    Class<?> rc=Class.forName("io.github.amail80.dndcleaner.DndFs$Result");
    Constructor<?> ctor=rc.getDeclaredConstructor(boolean.class,boolean.class,long.class,boolean.class); ctor.setAccessible(true);
    Method rec=DNDCleanerPlugin.class.getDeclaredMethod("record",rc,String.class); rec.setAccessible(true);
    DNDCleanerPlugin pr=newPlugin(t0,0,true,false,true,false);
    long c0=getL(pr,"total_count"), b0=getL(pr,"total_bytes");
    rec.invoke(pr, ctor.newInstance(true,true,1000L,false), "ok");   // success
    check("record success increments count", getL(pr,"total_count")==c0+1);
    check("record success adds bytes",       getL(pr,"total_bytes")==b0+1000);
    long c1=getL(pr,"total_count"), b1=getL(pr,"total_bytes");
    rec.invoke(pr, ctor.newInstance(true,false,500L,false), "partial"); // partial -> NOT counted
    check("record partial: count unchanged", getL(pr,"total_count")==c1);
    check("record partial: bytes unchanged", getL(pr,"total_bytes")==b1);
    rec.invoke(pr, ctor.newInstance(true,false,500L,true), "dry");      // dry -> NOT counted
    check("record dry-run: count unchanged", getL(pr,"total_count")==c1);
    rec.invoke(pr, ctor.newInstance(false,false,0L,false), "none");     // not existed -> nothing
    check("record none: count unchanged",    getL(pr,"total_count")==c1);

    // ---------- doSweep edge cases on real FS ----------
    File active=Files.createTempDirectory("sw").toFile();
    String Hempty="1111111111111111111111111111111111111111";
    String Hnested="2222222222222222222222222222222222222222";
    String Horph =  "3333333333333333333333333333333333333333";
    String Hlower="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";   // lowercase orphan
    String Hnodnd="4444444444444444444444444444444444444444";   // hash dir w/o dnd
    // empty dnd (folder exists, no files)
    new File(new File(active,Hempty),"dnd").mkdirs();
    // nested dnd
    wb(new File(new File(active,Hnested),"dnd/sub1/sub2/f.bin"), 4096);
    // orphan (no matching download)
    wb(new File(new File(active,Horph),"dnd/o.bin"), 2048);
    // lowercase orphan
    wb(new File(new File(active,Hlower),"dnd/l.bin"), 64);
    // hash dir WITHOUT dnd (e.g. some other state dir) -> must NOT be deleted
    wb(new File(active,Hnodnd+File.separator+"other.bin"), 10);
    // a non-hex directory -> ignored
    new File(active,"logs").mkdirs(); wb(new File(active,"logs/x"),5);

    DNDCleanerPlugin ps=newPlugin(active,0,true,false,true,false);
    setDownloads(ps,new Download[0]); // no loaded downloads -> all are orphans
    sweep(ps,true);
    check("empty dnd cleaned",        !new File(new File(active,Hempty),"dnd").exists());
    check("nested dnd cleaned",       !new File(new File(active,Hnested),"dnd").exists());
    check("orphan dnd cleaned",       !new File(new File(active,Horph),"dnd").exists());
    check("lowercase orphan cleaned", !new File(new File(active,Hlower),"dnd").exists());
    check("hash-dir-without-dnd preserved", new File(active,Hnodnd).exists() && new File(active,Hnodnd+File.separator+"other.bin").exists());
    check("non-hex dir untouched",    new File(active,"logs").exists());
    check("nested bytes counted (>=4096)", getL(ps,"total_bytes")>=4096);
    check("empty dnd counted (existed)", getL(ps,"total_count")>=4); // empty,nested,orphan,lower

    // ---------- settle guard in real sweep ----------
    File active2=Files.createTempDirectory("sw2").toFile();
    String Hs="5555555555555555555555555555555555555555";
    File dndFresh=new File(new File(active2,Hs),"dnd"); wb(new File(dndFresh,"f.bin"),100); // mtime = now
    DNDCleanerPlugin psg=newPlugin(active2,30,true,false,true,false); // settle 30s
    setDownloads(psg,new Download[0]);
    sweep(psg,false); // NON-manual -> settle applies
    check("fresh dnd NOT cleaned (move in progress)", dndFresh.exists());
    ageTree(new File(active2,Hs), System.currentTimeMillis()-120000); // age 2 min
    sweep(psg,false);
    check("aged dnd cleaned after settle", !dndFresh.exists());

    // ---------- remove_empty_parent=false ----------
    File active3=Files.createTempDirectory("sw3").toFile();
    String Hp="6666666666666666666666666666666666666666";
    File hp=new File(active3,Hp); File dndp=new File(hp,"dnd"); wb(new File(dndp,"f.bin"),10);
    DNDCleanerPlugin pkp=newPlugin(active3,0,true,false,false /*keep parent*/,false);
    setDownloads(pkp,new Download[0]); sweep(pkp,true);
    check("keep-parent: dnd gone", !dndp.exists());
    check("keep-parent: empty <hash> remains", hp.exists());

    // ---------- dry_run sweep deletes nothing ----------
    File active4=Files.createTempDirectory("sw4").toFile();
    String Hd="7777777777777777777777777777777777777777";
    File dndd=new File(new File(active4,Hd),"dnd"); wb(new File(dndd,"f.bin"),777);
    DNDCleanerPlugin pdry=newPlugin(active4,0,true,false,true,true /*dry*/);
    setDownloads(pdry,new Download[0]); sweep(pdry,true);
    check("dry-run: dnd preserved", dndd.exists());
    check("dry-run: stats not incremented", getL(pdry,"total_count")==0);

    // ---------- onStop end-to-end through the REAL single-thread executor ----------
    File a5=Files.createTempDirectory("onstop").toFile();
    byte[] h5=hb((byte)0x5A); String hex5=ByteFormatter.encodeString(h5);
    File dnd5=new File(new File(a5,hex5),"dnd"); wb(new File(dnd5,"f.bin"),4096);
    DNDCleanerPlugin pos=newPlugin(a5,0,false,false,true,false); // only_complete OFF, settle 0
    java.util.concurrent.ScheduledExecutorService ex=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    set(pos,"exec",ex); setDownloads(pos,new Download[0]);
    java.lang.reflect.Method onStop=DNDCleanerPlugin.class.getDeclaredMethod("onStop",Download.class); onStop.setAccessible(true);
    onStop.invoke(pos, dl(Download.ST_STOPPED,true,h5,"stopme"));
    boolean cleaned=false; for(int i=0;i<80 && !cleaned;i++){ if(!dnd5.exists()) cleaned=true; else Thread.sleep(25); }
    check("onStop end-to-end: dnd cleaned via executor", cleaned);
    check("onStop end-to-end: stats updated", getL(pos,"total_count")>=1 && getL(pos,"total_bytes")>=4096);
    ex.shutdownNow();

    // ---------- onStop respects only_complete (incomplete stopped -> preserved) ----------
    File a6=Files.createTempDirectory("onstop2").toFile();
    byte[] h6=hb((byte)0x6B); String hex6=ByteFormatter.encodeString(h6);
    File dnd6=new File(new File(a6,hex6),"dnd"); wb(new File(dnd6,"f.bin"),100);
    DNDCleanerPlugin pos2=newPlugin(a6,0,true,false,true,false); // only_complete ON
    java.util.concurrent.ScheduledExecutorService ex2=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    set(pos2,"exec",ex2); setDownloads(pos2,new Download[0]);
    onStop.invoke(pos2, dl(Download.ST_STOPPED,false,h6,"incomplete"));
    Thread.sleep(300);
    check("onStop only_complete: incomplete dnd preserved", dnd6.exists());
    ex2.shutdownNow();

    // ---------- future-dated folder: periodic skips, manual cleans ----------
    File a7=Files.createTempDirectory("future").toFile();
    String H7="8888888888888888888888888888888888888888";
    File dnd7=new File(new File(a7,H7),"dnd"); wb(new File(dnd7,"f.bin"),100);
    ageTree(new File(a7,H7), System.currentTimeMillis()+3600000L); // 1h in the future
    DNDCleanerPlugin pf=newPlugin(a7,30,true,false,true,false); // settle 30s
    setDownloads(pf,new Download[0]);
    sweep(pf,false); check("future-dated: periodic skips", dnd7.exists());
    sweep(pf,true);  check("future-dated: manual cleans", !dnd7.exists());

    // ---------- (A) full lifecycle: initialize + unload (+ idempotent second unload) ----------
    Method init=DNDCleanerPlugin.class.getDeclaredMethod("initialize", cls("com.biglybt.pif.PluginInterface")); init.setAccessible(true);
    Method unl =DNDCleanerPlugin.class.getDeclaredMethod("unload"); unl.setAccessible(true);
    DNDCleanerPlugin life=new DNDCleanerPlugin();
    boolean initOk=true; try{ init.invoke(life, mockPI(false,new Download[0])); }catch(Throwable t){ initOk=false; }
    check("lifecycle: initialize() succeeds", initOk);
    check("lifecycle: executor armed after init", getF(life,"exec")!=null);
    check("lifecycle: params built (enabled non-null)", getF(life,"enabled")!=null);
    boolean unlOk=true; try{ unl.invoke(life); }catch(Throwable t){ unlOk=false; }
    check("lifecycle: unload() succeeds", unlOk);
    check("lifecycle: executor cleared after unload", getF(life,"exec")==null);
    boolean unl2=true; try{ unl.invoke(life); }catch(Throwable t){ unl2=false; }
    check("lifecycle: second unload() is a no-op", unl2);

    // ---------- (B) config-UI failure must NOT kill the plugin ----------
    DNDCleanerPlugin lifeB=new DNDCleanerPlugin();
    boolean initB=true; try{ init.invoke(lifeB, mockPI(true,new Download[0])); }catch(Throwable t){ initB=false; }
    check("UI-fail: initialize still succeeds", initB);
    check("UI-fail: executor still armed (cleanup works)", getF(lifeB,"exec")!=null);
    check("UI-fail: params left null (defaults used)", getF(lifeB,"enabled")==null);
    try{ unl.invoke(lifeB); }catch(Throwable t){}

    // ---------- (C) periodic scan actually fires through the executor ----------
    File aC=Files.createTempDirectory("periodic").toFile();
    String HC="9999999999999999999999999999999999999999";
    File dndC=new File(new File(aC,HC),"dnd"); wb(new File(dndC,"f.bin"),256);
    DNDCleanerPlugin pc=newPlugin(aC,0,true,false,true,false);
    set(pc,"scan_interval",ip(1)); setDownloads(pc,new Download[0]);
    java.util.concurrent.ScheduledExecutorService exC=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    set(pc,"exec",exC);
    Method sns=DNDCleanerPlugin.class.getDeclaredMethod("scheduleNextScan"); sns.setAccessible(true); sns.invoke(pc);
    boolean cleanedC=false; for(int i=0;i<160 && !cleanedC;i++){ if(!dndC.exists()) cleanedC=true; else Thread.sleep(25); }
    check("periodic scan fires via executor and cleans orphan", cleanedC);
    set(pc,"exec",null); exC.shutdownNow();

    // ---------- (D) onStop disabled (clean_on_stop=false) -> no-op ----------
    File aD=Files.createTempDirectory("onstopoff").toFile();
    byte[] hD=hb((byte)0x7C); String hexD=ByteFormatter.encodeString(hD);
    File dndD=new File(new File(aD,hexD),"dnd"); wb(new File(dndD,"f.bin"),100);
    DNDCleanerPlugin pd=newPlugin(aD,0,false,false,true,false);
    set(pd,"clean_on_stop",bp(false));
    java.util.concurrent.ScheduledExecutorService exD=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    set(pd,"exec",exD); setDownloads(pd,new Download[0]);
    onStop.invoke(pd, dl(Download.ST_STOPPED,true,hD,"x")); Thread.sleep(200);
    check("onStop disabled: dnd preserved", dndD.exists());
    exD.shutdownNow();

    // ---------- (E) cleanDownload guards: null torrent / null hash ----------
    Method cd=DNDCleanerPlugin.class.getDeclaredMethod("cleanDownload",Download.class,long.class,boolean.class); cd.setAccessible(true);
    File aE=Files.createTempDirectory("cdguard").toFile();
    DNDCleanerPlugin pe2=newPlugin(aE,0,false,false,true,false);
    Map<String,Object> dn=new HashMap<>(); dn.put("getState",Download.ST_STOPPED); dn.put("isComplete",true); dn.put("getTorrent",null); dn.put("getName","nt");
    boolean g1=true; try{ cd.invoke(pe2, mock(Download.class,dn), 0L, false); }catch(Throwable t){ g1=false; }
    check("cleanDownload null-torrent: no crash", g1);
    Torrent torNoHash=mock(Torrent.class, m1("getHash",null));
    Map<String,Object> dh=new HashMap<>(); dh.put("getState",Download.ST_STOPPED); dh.put("isComplete",true); dh.put("getTorrent",torNoHash); dh.put("getName","nh");
    boolean g2=true; try{ cd.invoke(pe2, mock(Download.class,dh), 0L, false); }catch(Throwable t){ g2=false; }
    check("cleanDownload null-hash: no crash", g2);

    // ---------- (F) doSweep resilient to a download that throws ----------
    File aF=Files.createTempDirectory("sweepresil").toFile();
    String HF="1212121212121212121212121212121212121212";
    File dndF=new File(new File(aF,HF),"dnd"); wb(new File(dndF,"o.bin"),64);
    DNDCleanerPlugin pf2=newPlugin(aF,0,true,false,true,false);
    Download dThrow=(Download)Proxy.newProxyInstance(Download.class.getClassLoader(), new Class[]{Download.class}, (p,m,ar)->{
      if(m.getName().equals("getTorrent")) throw new RuntimeException("boom");
      Class<?> rt=m.getReturnType(); if(rt==boolean.class)return false; if(rt==int.class)return 0; if(rt==long.class)return 0L; return null;
    });
    setDownloads(pf2,new Download[]{dThrow});
    boolean swOk=true; try{ sweep(pf2,true); }catch(Throwable t){ swOk=false; }
    check("doSweep resilient to throwing download", swOk);
    check("doSweep still cleans orphan despite throwing download", !dndF.exists());

    // ---------- (G) nonexistent active dir -> no crash, no-op ----------
    DNDCleanerPlugin pg=newPlugin(new File("/tmp/dnd-no-such-"+System.nanoTime()),0,true,false,true,false);
    setDownloads(pg,new Download[0]);
    boolean gOk=true; try{ sweep(pg,true); }catch(Throwable t){ gOk=false; }
    check("doSweep nonexistent active dir: no crash", gOk);

    // ---------- (H) formatSize thresholds ----------
    Method fs=DNDCleanerPlugin.class.getDeclaredMethod("formatSize",long.class); fs.setAccessible(true);
    check("formatSize 0",        fs.invoke(null,0L).equals("0 B"));
    check("formatSize 1023 B",   fs.invoke(null,1023L).equals("1023 B"));
    check("formatSize 1.00 KB",  fs.invoke(null,1024L).equals("1.00 KB"));
    check("formatSize 1.00 MB",  fs.invoke(null,1048576L).equals("1.00 MB"));
    check("formatSize 1.00 GB",  fs.invoke(null,1073741824L).equals("1.00 GB"));

    // ---------- clean_orphans toggle ----------
    File aO=Files.createTempDirectory("orphtoggle").toFile();
    byte[] hL=hb((byte)0x9A); String hexL=ByteFormatter.encodeString(hL).toUpperCase(java.util.Locale.US);
    File dndL=new File(new File(aO,hexL),"dnd"); wb(new File(dndL,"f.bin"),100);
    String HO="2323232323232323232323232323232323232323";
    File dndO=new File(new File(aO,HO),"dnd"); wb(new File(dndO,"o.bin"),100);
    DNDCleanerPlugin po=newPlugin(aO,0,true,false,true,false);
    set(po,"clean_orphans",bp(false));                 // orphan cleaning OFF
    setDownloads(po,new Download[]{ dl(Download.ST_STOPPED,true,hL,"loaded") });
    sweep(po,true);
    check("clean_orphans=false: loaded-download dnd still cleaned", !dndL.exists());
    check("clean_orphans=false: orphan dnd preserved",             dndO.exists());
    DNDCleanerPlugin po2=newPlugin(aO,0,true,false,true,false);    // clean_orphans null -> default true
    setDownloads(po2,new Download[0]);
    sweep(po2,true);
    check("clean_orphans default(on): orphan now cleaned",         !dndO.exists());

    System.out.println("\nRESULT: "+passed+" passed, "+failed+" failed");
    for(File f: new File[]{t0,active,active2,active3,active4,a5,a6,a7,aC,aD,aE,aF,aO}) del(f);
    if(failed>0) System.exit(1);
  }
  static void del(File f){ if(f.isDirectory()){File[] k=f.listFiles(); if(k!=null) for(File c:k) del(c);} f.delete(); }
}
