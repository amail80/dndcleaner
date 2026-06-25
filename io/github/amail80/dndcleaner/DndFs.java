package io.github.amail80.dndcleaner;

import java.io.File;

/**
 * Pure filesystem logic for DND cleanup. No BiglyBT dependencies, so it can be
 * unit-tested standalone. Targets active/<HEXHASH>/dnd.
 */
public final class DndFs {

    private DndFs() {}

    /** Outcome of attempting to clean one torrent's dnd folder. */
    public static final class Result {
        public final boolean existed;       // dnd folder was present
        public final boolean fullyDeleted;  // dnd folder fully removed
        public final long    bytes;         // size measured before deletion
        public final boolean dryRun;
        Result(boolean existed, boolean fullyDeleted, long bytes, boolean dryRun) {
            this.existed = existed; this.fullyDeleted = fullyDeleted;
            this.bytes = bytes; this.dryRun = dryRun;
        }
        static final Result NONE = new Result(false, false, 0L, false);
    }

    /**
     * True for a 40-char hex string (BiglyBT info-hash folder name).
     * 40 is correct for every torrent type: BiglyBT's Torrent.getHash() returns
     * 20 bytes for v1/hybrid (SHA-1) and the SHA-256 truncated to 20 bytes for
     * v2-only torrents, and the active/<hash> dir is named from exactly that
     * value (TOTorrentImpl: torrent_hash = first 20 bytes). A full 64-hex SHA-256
     * is never used as a state-dir name, so do not broaden this to 64.
     */
    public static boolean isHexHash(String s) {
        if (s == null || s.length() != 40) return false;
        for (int i = 0; i < 40; i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    /** True if f is a symbolic link (checked without following it). */
    private static boolean isSymlink(File f) {
        try { return java.nio.file.Files.isSymbolicLink(f.toPath()); }
        catch (Throwable t) { return false; }
    }

    /** Recursive sum of file lengths under f (0 for missing). Does not follow symlinks. */
    public static long treeSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (isSymlink(f)) return 0L;            // never measure through a link target
        if (f.isFile()) return f.length();
        long total = 0L;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) total += treeSize(k);
        return total;
    }

    /** Most recent lastModified() in the tree (0 if none). */
    public static long newestMTime(File f) {
        if (f == null || !f.exists()) return 0L;
        long newest = f.lastModified();
        if (!isSymlink(f) && f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) {
                long m = newestMTime(k);
                if (m > newest) newest = m;
            }
        }
        return newest;
    }

    /** Stable = nothing in the tree was modified within the last settleMillis. */
    public static boolean isStable(File dir, long settleMillis, long nowMillis) {
        if (settleMillis <= 0) return true;
        long newest = newestMTime(dir);
        if (newest <= 0) return true;
        return (nowMillis - newest) >= settleMillis;
    }

    /**
     * Recursively delete f. Returns true if f no longer exists afterwards.
     * Symlinks are removed as links - their targets are never followed or deleted,
     * so a dnd folder (or anything inside it) that happens to be a link cannot lead
     * to data outside the tree being destroyed. Dangling links are removed too.
     */
    public static boolean deleteTree(File f) {
        if (f == null) return true;
        if (isSymlink(f)) { f.delete(); return !f.exists(); }
        if (!f.exists()) return true;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        if (f.delete()) return true;
        return !f.exists();
    }

    /**
     * Clean active/<hex>/dnd.
     *   removeEmptyParent - after deleting dnd, also remove the now-empty <hex> dir.
     *   dryRun            - measure only, delete nothing.
     */
    public static Result clean(File activeDir, String hex, boolean removeEmptyParent, boolean dryRun) {
        if (activeDir == null || !isHexHash(hex)) return Result.NONE;
        File hashDir = new File(activeDir, hex);
        File dnd     = new File(hashDir, "dnd");
        if (!dnd.exists()) return Result.NONE;

        long size = treeSize(dnd);
        if (dryRun) return new Result(true, false, size, true);

        boolean ok = deleteTree(dnd);
        if (ok && removeEmptyParent) {
            String[] kids = hashDir.list();
            if (kids != null && kids.length == 0) hashDir.delete();
        }
        return new Result(true, ok, size, false);
    }
}
