import io.github.amail80.dndcleaner.DndFs;
import java.io.*;
import java.nio.file.*;

public class DndFsTest {
    static int passed = 0, failed = 0;
    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS  " + name); }
        else      { failed++; System.out.println("  FAIL  " + name); }
    }

    static File tmpRoot;
    static File mk(File parent, String name, boolean dir) throws IOException {
        File f = new File(parent, name);
        if (dir) f.mkdirs(); else { f.getParentFile().mkdirs(); try (FileOutputStream o = new FileOutputStream(f)) { o.write(new byte[0]); } }
        return f;
    }
    static void writeBytes(File f, int n) throws IOException {
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(new byte[n]); }
    }

    public static void main(String[] a) throws Exception {
        tmpRoot = Files.createTempDirectory("dndtest").toFile();

        // --- isHexHash ---
        check("hex valid",   DndFs.isHexHash("D3FA77E4D48D784BA153BC5252BE263DEE8FD1CC"));
        check("hex lower",   DndFs.isHexHash("d3fa77e4d48d784ba153bc5252be263dee8fd1cc"));
        check("hex too short", !DndFs.isHexHash("D3FA77E4"));
        check("hex non-hex",  !DndFs.isHexHash("Z3FA77E4D48D784BA153BC5252BE263DEE8FD1CC"));
        check("hex null",     !DndFs.isHexHash(null));

        // --- treeSize ---
        File active = new File(tmpRoot, "active");
        String H1 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
        File dnd1 = new File(new File(active, H1), "dnd");
        writeBytes(new File(dnd1, "a.dat"), 1000);
        writeBytes(new File(dnd1, "sub/b.dat"), 2048);
        check("treeSize sums nested", DndFs.treeSize(dnd1) == 3048);
        check("treeSize missing = 0", DndFs.treeSize(new File(active, "nope")) == 0);

        // --- clean: present dnd, remove empty parent ---
        DndFs.Result r1 = DndFs.clean(active, H1, true, false);
        check("clean existed",        r1.existed);
        check("clean fullyDeleted",   r1.fullyDeleted);
        check("clean bytes correct",  r1.bytes == 3048);
        check("clean dnd gone",       !dnd1.exists());
        check("clean empty parent removed", !new File(active, H1).exists());

        // --- clean: missing dnd => NONE ---
        DndFs.Result r2 = DndFs.clean(active, "1111111111111111111111111111111111111111", true, false);
        check("clean missing => not existed", !r2.existed && r2.bytes == 0);

        // --- dryRun: measures, deletes nothing ---
        String H3 = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC";
        File dnd3 = new File(new File(active, H3), "dnd");
        writeBytes(new File(dnd3, "x.dat"), 500);
        DndFs.Result r3 = DndFs.clean(active, H3, true, true /*dryRun*/);
        check("dryRun reports size", r3.dryRun && r3.bytes == 500);
        check("dryRun deletes nothing", dnd3.exists());

        // --- removeEmptyParent=false leaves empty hash dir ---
        String H4 = "DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD";
        File hash4 = new File(active, H4);
        File dnd4 = new File(hash4, "dnd");
        writeBytes(new File(dnd4, "y.dat"), 10);
        DndFs.clean(active, H4, false /*keep parent*/, false);
        check("keep-parent: dnd gone", !dnd4.exists());
        check("keep-parent: empty hash dir remains", hash4.exists());

        // --- safety: parent NOT removed if it holds non-dnd content ---
        String H5 = "EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE";
        File hash5 = new File(active, H5);
        File dnd5 = new File(hash5, "dnd");
        writeBytes(new File(dnd5, "z.dat"), 10);
        writeBytes(new File(hash5, "stray.txt"), 5); // unexpected sibling
        DndFs.clean(active, H5, true, false);
        check("safety: dnd gone", !dnd5.exists());
        check("safety: non-empty parent preserved", hash5.exists() && new File(hash5, "stray.txt").exists());

        // --- safety: flat state file <hash>.dat must survive ---
        String H6 = "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF";
        File datFile = new File(active, H6 + ".dat");
        File datBak  = new File(active, H6 + ".dat.bak");
        writeBytes(datFile, 100);
        writeBytes(datBak, 100);
        File dnd6 = new File(new File(active, H6), "dnd");
        writeBytes(new File(dnd6, "w.dat"), 10);
        DndFs.clean(active, H6, true, false);
        check("state .dat survives clean", datFile.exists());
        check("state .dat.bak survives clean", datBak.exists());
        check("dnd removed for H6", !dnd6.exists());

        // --- isStable ---
        File freshDir = new File(tmpRoot, "fresh"); freshDir.mkdirs();
        writeBytes(new File(freshDir, "f"), 1);
        long now = System.currentTimeMillis();
        check("isStable false for fresh (settle 10s)", !DndFs.isStable(freshDir, 10000, now));
        check("isStable true settle=0", DndFs.isStable(freshDir, 0, now));
        new File(freshDir, "f").setLastModified(now - 60000); // 60s old
        freshDir.setLastModified(now - 60000);                  // age the dir too (mtime bumps when contents change)
        check("isStable true for old file+dir", DndFs.isStable(freshDir, 10000, now));

        // --- deleteTree on missing returns true ---
        check("deleteTree missing => true", DndFs.deleteTree(new File(tmpRoot, "ghost")));

        // --- isHexHash extras: v2 full SHA-256 (64 hex) must NOT be treated as a hash ---
        check("hex 64 (v2 full) rejected", !DndFs.isHexHash("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));
        check("hex 41 rejected", !DndFs.isHexHash("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));
        check("hex 39 rejected", !DndFs.isHexHash("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));
        check("hex with space rejected", !DndFs.isHexHash("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA "));
        check("hex empty rejected", !DndFs.isHexHash(""));

        // --- treeSize on a plain file returns its length ---
        File lone = new File(tmpRoot, "lone.bin"); writeBytes(lone, 512);
        check("treeSize(file) = length", DndFs.treeSize(lone) == 512);

        // --- isStable boundary + future timestamp ---
        File bnd = new File(tmpRoot, "bnd"); bnd.mkdirs(); writeBytes(new File(bnd, "x"), 1);
        long tn = System.currentTimeMillis();
        new File(bnd, "x").setLastModified(tn - 5000); bnd.setLastModified(tn - 5000);
        check("isStable exact boundary (delta==settle)", DndFs.isStable(bnd, 5000, tn)); // >= => stable
        check("isStable just under boundary",           !DndFs.isStable(bnd, 5001, tn));
        File fut = new File(tmpRoot, "fut"); fut.mkdirs(); writeBytes(new File(fut, "y"), 1);
        new File(fut, "y").setLastModified(tn + 3600000L); fut.setLastModified(tn + 3600000L);
        check("isStable future + settle>0 => not stable", !DndFs.isStable(fut, 10000, tn));
        check("isStable future + settle=0 => stable",      DndFs.isStable(fut, 0, tn));

        // --- clean on missing dnd => NONE ---
        DndFs.Result miss = DndFs.clean(active, "1111111111111111111111111111111111111111", true, false);
        check("clean missing: existed=false", !miss.existed && !miss.fullyDeleted && miss.bytes == 0);

        // --- a stray FILE named "dnd" is still removed (and counted) ---
        String Hf = "2222222222222222222222222222222222222222";
        File hfDir = new File(active, Hf); hfDir.mkdirs();
        writeBytes(new File(hfDir, "dnd"), 77);
        DndFs.Result fr = DndFs.clean(active, Hf, true, false);
        check("dnd-as-file: existed + fullyDeleted + size", fr.existed && fr.fullyDeleted && fr.bytes == 77);
        check("dnd-as-file: removed", !new File(hfDir, "dnd").exists());

        // --- SYMLINK SAFETY ---
        // (1) a symlink INSIDE dnd must not delete its target
        File ext = new File(tmpRoot, "external"); ext.mkdirs();
        File extFile = new File(ext, "precious.txt"); writeBytes(extFile, 123);
        String Hs1 = "3333333333333333333333333333333333333333";
        File dndS1 = new File(new File(active, Hs1), "dnd");
        writeBytes(new File(dndS1, "real.bin"), 10);
        try { Files.createSymbolicLink(new File(dndS1, "link").toPath(), ext.toPath()); } catch (Throwable e) {}
        DndFs.clean(active, Hs1, true, false);
        check("symlink-in-dnd: dnd removed", !dndS1.exists());
        check("symlink-in-dnd: target dir preserved", ext.exists());
        check("symlink-in-dnd: target file preserved", extFile.exists());

        // (2) when dnd ITSELF is a symlink, only the link is removed
        File ext2 = new File(tmpRoot, "external2"); ext2.mkdirs();
        File ext2File = new File(ext2, "keepme.txt"); writeBytes(ext2File, 55);
        String Hs2 = "4444444444444444444444444444444444444444";
        File hs2Dir = new File(active, Hs2); hs2Dir.mkdirs();
        boolean linkedTop = false;
        try { Files.createSymbolicLink(new File(hs2Dir, "dnd").toPath(), ext2.toPath()); linkedTop = true; } catch (Throwable e) {}
        if (linkedTop) {
            DndFs.Result s2 = DndFs.clean(active, Hs2, true, false);
            check("dnd-is-symlink: existed", s2.existed);
            check("dnd-is-symlink: link removed", !new File(hs2Dir, "dnd").exists());
            check("dnd-is-symlink: target dir preserved", ext2.exists());
            check("dnd-is-symlink: target file preserved", ext2File.exists());
            check("dnd-is-symlink: no size counted through link", s2.bytes == 0);
        }

        // (3) a dangling symlink inside dnd is removed so the folder can be deleted
        String Hs3 = "5555555555555555555555555555555555555555";
        File dndS3 = new File(new File(active, Hs3), "dnd");
        writeBytes(new File(dndS3, "g.bin"), 5);
        try { Files.createSymbolicLink(new File(dndS3, "broken").toPath(), new File(tmpRoot, "nope-target").toPath()); } catch (Throwable e) {}
        DndFs.Result s3 = DndFs.clean(active, Hs3, true, false);
        check("dangling-symlink: dnd fully removed", s3.fullyDeleted && !dndS3.exists());

        // --- clean()/deleteTree/isHexHash/isStable guard branches ---
        check("clean null activeDir => NONE",  !DndFs.clean(null, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", true, false).existed);
        check("clean non-hex name => NONE",    !DndFs.clean(active, "nothex", true, false).existed);
        check("deleteTree(null) => true",       DndFs.deleteTree(null));
        check("isHexHash mixed case => true",   DndFs.isHexHash("aAbBcCdDeEfF00112233445566778899AABBCCDD"));
        check("isStable missing dir => true",   DndFs.isStable(new File(tmpRoot, "no-such-dir"), 10000, System.currentTimeMillis()));

        System.out.println();
        System.out.println("RESULT: " + passed + " passed, " + failed + " failed");
        // cleanup
        deleteRec(tmpRoot);
        if (failed > 0) System.exit(1);
    }
    static void deleteRec(File f){ if(f.isDirectory()){File[] k=f.listFiles(); if(k!=null) for(File c:k) deleteRec(c);} f.delete(); }
}
