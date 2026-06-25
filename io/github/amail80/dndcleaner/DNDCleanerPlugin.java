package io.github.amail80.dndcleaner;

import java.io.File;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import com.biglybt.pif.PluginInterface;
import com.biglybt.pif.PluginException;
import com.biglybt.pif.UnloadablePlugin;
import com.biglybt.pif.PluginConfig;
import com.biglybt.pif.download.Download;
import com.biglybt.pif.download.DownloadListener;
import com.biglybt.pif.download.DownloadManagerListener;
import com.biglybt.pif.logging.LoggerChannel;
import com.biglybt.pif.torrent.Torrent;
import com.biglybt.pif.ui.UIManager;
import com.biglybt.pif.ui.model.BasicPluginConfigModel;
import com.biglybt.pif.ui.config.Parameter;
import com.biglybt.pif.ui.config.ParameterListener;
import com.biglybt.pif.ui.config.BooleanParameter;
import com.biglybt.pif.ui.config.IntParameter;
import com.biglybt.pif.ui.config.StringParameter;
import com.biglybt.pif.ui.config.ActionParameter;
import com.biglybt.pif.ui.config.InfoParameter;
import com.biglybt.pif.ui.config.LabelParameter;

import com.biglybt.core.util.ByteFormatter;
import com.biglybt.core.util.FileUtil;

/**
 * DND Cleaner - removes the per-torrent active/<hash>/dnd folders that
 * BiglyBT keeps for de-selected ("do not download") files. Useful for users who
 * accumulate downloads rather than seed: that boundary-piece data is dead weight
 * once the wanted files are on disk.
 *
 * Triggers:
 *   - when a download enters the STOPPED state (event driven), and/or
 *   - a periodic background scan (also catches files de-selected on already
 *     completed torrents, plus orphaned folders left by remove-keep-data), and
 *   - a manual "Clean now" sweep.
 *
 * All work runs on one daemon worker thread, so triggers never race each other
 * and a "Stop All" on a large library cannot spawn a thread per torrent.
 *
 * Safety: never touches actively downloading torrents (their boundary pieces are
 * in use); never deletes the flat <hash>.dat / .bak state files; waits a
 * "settle" period so an in-progress move into dnd is not deleted mid-flight.
 */
public class DNDCleanerPlugin implements UnloadablePlugin {

    private PluginInterface        plugin_interface;
    private LoggerChannel          channel;
    private PluginConfig           config;
    private BasicPluginConfigModel model;

    private BooleanParameter enabled;
    private BooleanParameter clean_on_stop;
    private IntParameter     scan_interval;       // seconds, 0 = off
    private IntParameter     settle_seconds;
    private BooleanParameter only_complete;
    private BooleanParameter clean_while_running;
    private BooleanParameter clean_orphans;
    private BooleanParameter remove_empty_parent;
    private BooleanParameter dry_run;
    private StringParameter  custom_path;          // blank = default active dir
    private InfoParameter    stats_info;

    private DownloadManagerListener dm_listener;

    /** Single daemon worker: serialises every clean (stop-triggered, periodic, manual). */
    private volatile ScheduledExecutorService exec;

    // stats - only ever mutated on the exec thread (or once, before exec starts)
    private long total_bytes;
    private long total_count;

    private InfoParameter last_result;             // result of the last manual "Clean now"
    private int  run_cleaned, run_locked, run_dry; // per-sweep counters (single worker thread)
    private long run_bytes, run_drybytes;

    private final DownloadListener dl_listener =
        new DownloadListener() {
            public void stateChanged(Download d, int old_state, int new_state) {
                if (new_state == Download.ST_STOPPED && old_state != Download.ST_STOPPED) {
                    onStop(d);
                }
            }
            public void positionChanged(Download d, int oldPosition, int newPosition) { }
        };

    // ----------------------------------------------------------------- lifecycle

    public void initialize(PluginInterface pi) throws PluginException {

        plugin_interface = pi;
        channel = pi.getLogger().getChannel("DND Cleaner");
        config  = pi.getPluginconfig();

        total_bytes = config.getPluginLongParameter("stats.bytes", 0);
        total_count = config.getPluginLongParameter("stats.count", 0);

        try { buildConfigUI(pi); }
        catch (Throwable e) { log("config UI unavailable, running with defaults", e); }

        exec = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "DNDCleaner");
                t.setDaemon(true);
                return t;
            }
        });

        dm_listener = new DownloadManagerListener() {
            public void downloadAdded(Download d)   { d.addListener(dl_listener); }
            public void downloadRemoved(Download d) { d.removeListener(dl_listener); }
        };
        pi.getDownloadManager().addListener(dm_listener, true); // notify of existing

        scheduleNextScan();
        log("DND Cleaner initialised");
    }

    public void unload() throws PluginException {
        ScheduledExecutorService e = exec;
        exec = null;                 // stop the self-rescheduling scan from re-arming
        if (e != null) e.shutdownNow();

        if (dm_listener != null) {
            try {
                Download[] dls = plugin_interface.getDownloadManager().getDownloads();
                for (Download d : dls) { try { d.removeListener(dl_listener); } catch (Throwable t) {} }
                plugin_interface.getDownloadManager().removeListener(dm_listener);
            } catch (Throwable t) {}
            dm_listener = null;
        }
        if (model != null) { try { model.destroy(); } catch (Throwable t) {} model = null; }
    }

    // ----------------------------------------------------------------- config UI

    private void buildConfigUI(PluginInterface pi) {
        UIManager ui = pi.getUIManager();
        model = ui.createBasicPluginConfigModel("dndcleaner");

        enabled             = model.addBooleanParameter2("dndcleaner.enabled",             "dndcleaner.enabled",             true);
        clean_on_stop       = model.addBooleanParameter2("dndcleaner.clean_on_stop",       "dndcleaner.clean_on_stop",       true);
        scan_interval       = model.addIntParameter2    ("dndcleaner.scan_interval",       "dndcleaner.scan_interval",       60, 0, 86400);
        settle_seconds      = model.addIntParameter2    ("dndcleaner.settle_seconds",      "dndcleaner.settle_seconds",      8, 0, 600);
        only_complete       = model.addBooleanParameter2("dndcleaner.only_complete",       "dndcleaner.only_complete",       true);
        clean_while_running = model.addBooleanParameter2("dndcleaner.clean_while_running", "dndcleaner.clean_while_running", false);
        final LabelParameter clean_while_running_note = model.addLabelParameter2("dndcleaner.clean_while_running.note");
        clean_orphans       = model.addBooleanParameter2("dndcleaner.clean_orphans",       "dndcleaner.clean_orphans",       true);
        remove_empty_parent = model.addBooleanParameter2("dndcleaner.remove_empty_parent", "dndcleaner.remove_empty_parent", true);
        dry_run             = model.addBooleanParameter2("dndcleaner.dry_run",             "dndcleaner.dry_run",             false);
        custom_path         = model.addStringParameter2 ("dndcleaner.custom_path",         "dndcleaner.custom_path",         "");
        stats_info          = model.addInfoParameter2   ("dndcleaner.stats",               statsText());
        last_result         = model.addInfoParameter2   ("dndcleaner.last_result",         "");

        final ActionParameter clean_now = model.addActionParameter2("dndcleaner.clean_now.label", "dndcleaner.clean_now.button");
        clean_now.setStyle(ActionParameter.STYLE_BUTTON);
        clean_now.addListener(new ParameterListener() {
            public void parameterChanged(Parameter p) {
                submit(new Runnable() { public void run() { doSweep(true); } }, "manual sweep");
            }
        });

        try {
            model.createGroup("dndcleaner.group.triggers",  clean_on_stop, scan_interval, settle_seconds);
            model.createGroup("dndcleaner.group.scope",     only_complete, clean_while_running, clean_while_running_note, clean_orphans);
            model.createGroup("dndcleaner.group.behaviour", remove_empty_parent, custom_path, dry_run);
            model.createGroup("dndcleaner.group.actions",   clean_now, last_result, stats_info);
        } catch (Throwable e) { /* grouping is cosmetic */ }
    }

    private String statsText() {
        String count = String.valueOf(total_count);
        String freed = formatSize(total_bytes);
        try {
            String t = plugin_interface.getUtilities().getLocaleUtilities()
                           .getLocalisedMessageText("dndcleaner.stats.value");
            if (t != null && t.contains("{0}")) return t.replace("{0}", count).replace("{1}", freed);
        } catch (Throwable ignore) { /* fall back to English */ }
        return count + " folders, " + freed + " freed";
    }

    // ----------------------------------------------------------------- scheduling

    /** Run now on the single worker, swallowing rejection after unload. */
    private void submit(final Runnable body, final String what) {
        ScheduledExecutorService e = exec;
        if (e == null) return;
        try {
            e.execute(new Runnable() {
                public void run() { try { body.run(); } catch (Throwable t) { log(what + " error", t); } }
            });
        } catch (Throwable t) { /* shutting down */ }
    }

    private void schedule(final Runnable body, long delaySec, final String what) {
        ScheduledExecutorService e = exec;
        if (e == null) return;
        try {
            e.schedule(new Runnable() {
                public void run() { try { body.run(); } catch (Throwable t) { log(what + " error", t); } }
            }, delaySec, TimeUnit.SECONDS);
        } catch (Throwable t) { /* shutting down */ }
    }

    /** Periodic scan: self-reschedules so a runtime interval change is honoured; 0 = paused (re-checks each minute). */
    private void scheduleNextScan() {
        ScheduledExecutorService e = exec;
        if (e == null) return;
        int iv = val(scan_interval, 60);
        long delay = (iv > 0) ? iv : 60;
        try {
            e.schedule(new Runnable() {
                public void run() {
                    try { if (val(scan_interval, 60) > 0) doSweep(false); }
                    catch (Throwable t) { log("scan error", t); }
                    finally { scheduleNextScan(); }
                }
            }, delay, TimeUnit.SECONDS);
        } catch (Throwable t) { /* shutting down */ }
    }

    private void onStop(final Download d) {
        if (!val(enabled, true) || !val(clean_on_stop, true)) return;
        final int settleSec = val(settle_seconds, 8);
        schedule(new Runnable() {
            public void run() { cleanDownload(d, (long) settleSec * 1000L, false); }
        }, settleSec, "stop-clean");                 // wait, then verify the folder has settled
    }

    // ----------------------------------------------------------------- core

    private File resolveActiveDir() {
        String custom = val(custom_path, "").trim();
        if (custom.length() > 0) return new File(custom);
        return FileUtil.getUserFile("active");
    }

    /** Is it safe + wanted to clean this download's dnd right now? */
    private boolean eligible(Download d) {
        if (val(only_complete, true) && !d.isComplete()) return false;
        int st = d.getState();
        if (st == Download.ST_STOPPED || st == Download.ST_QUEUED || st == Download.ST_ERROR) {
            return true;                              // not running -> files closed -> safe
        }
        if (st == Download.ST_SEEDING) {
            return val(clean_while_running, false);   // complete & seeding -> opt-in only
        }
        return false;                                // downloading / preparing / ready / waiting / stopping -> never
    }

    /** Clean a single loaded download. */
    private void cleanDownload(Download d, long settleMillis, boolean manual) {
        if (!val(enabled, true)) return;
        if (!eligible(d)) return;                     // manual still respects safety gating
        try {
            Torrent t = d.getTorrent();
            if (t == null) return;
            byte[] h = t.getHash();
            if (h == null) return;
            String hex = ByteFormatter.encodeString(h);
            File active = resolveActiveDir();
            if (active == null) return;
            File dnd = new File(new File(active, hex), "dnd");
            if (!dnd.exists()) return;
            if (!DndFs.isStable(dnd, settleMillis, System.currentTimeMillis())) return; // move in progress
            DndFs.Result r = DndFs.clean(active, hex, val(remove_empty_parent, true), val(dry_run, false));
            record(r, d.getName());
        } catch (Throwable e) {
            log("clean(download) error", e);
        }
    }

    /** Full sweep: all eligible loaded downloads + orphan folders on disk. */
    private void doSweep(boolean manual) {
        if (!val(enabled, true)) return;
        File active = resolveActiveDir();
        if (active == null || !active.isDirectory()) return;

        long settleMillis = manual ? 0L : (long) val(settle_seconds, 8) * 1000L;
        boolean rmParent  = val(remove_empty_parent, true);
        boolean dry       = val(dry_run, false);
        long now          = System.currentTimeMillis();
        run_cleaned = 0; run_locked = 0; run_dry = 0; run_bytes = 0L; run_drybytes = 0L;

        Set<String> loaded = new HashSet<String>();

        // 1) loaded downloads
        try {
            Download[] dls = plugin_interface.getDownloadManager().getDownloads();
            for (Download d : dls) {
                try {
                    Torrent t = d.getTorrent();
                    if (t == null) continue;
                    byte[] h = t.getHash();
                    if (h == null) continue;
                    String hex = ByteFormatter.encodeString(h).toUpperCase(Locale.US);
                    loaded.add(hex);
                    if (!eligible(d)) continue;
                    File dnd = new File(new File(active, hex), "dnd");
                    if (!dnd.exists()) continue;
                    if (!DndFs.isStable(dnd, settleMillis, now)) continue;
                    DndFs.Result r = DndFs.clean(active, hex, rmParent, dry);
                    record(r, d.getName());
                } catch (Throwable e) { log("sweep(download) error", e); }
            }
        } catch (Throwable e) { log("sweep(list) error", e); }

        // 2) orphan dnd folders (hash not loaded). Optional: some users keep these
        //    on purpose (e.g. removed from list but want to reseed later).
        if (val(clean_orphans, true)) {
            File[] subs = active.listFiles();
            if (subs != null) {
                for (File sub : subs) {
                    try {
                        if (!sub.isDirectory()) continue;
                        String name = sub.getName();
                        if (!DndFs.isHexHash(name)) continue;
                        if (loaded.contains(name.toUpperCase(Locale.US))) continue;
                        File dnd = new File(sub, "dnd");
                        if (!dnd.exists()) continue;
                        if (!DndFs.isStable(dnd, settleMillis, now)) continue;
                        DndFs.Result r = DndFs.clean(active, name, rmParent, dry);
                        record(r, "orphan " + name);
                    } catch (Throwable e) { log("sweep(orphan) error", e); }
                }
            }
        }

        if (manual) updateLastResult();
    }

    /** Record an outcome: log it and update/persist stats. Runs on the single worker thread. */
    private void record(DndFs.Result r, String label) {
        if (!r.existed) return;
        if (r.dryRun) {
            run_dry++; run_drybytes += r.bytes;
            log("[dry-run] would free " + formatSize(r.bytes) + " - " + label, null);
            return;
        }
        if (r.fullyDeleted) {
            total_bytes += r.bytes;
            total_count += 1;
            run_cleaned++; run_bytes += r.bytes;
            try {
                config.setPluginParameter("stats.bytes", total_bytes);
                config.setPluginParameter("stats.count", total_count);
            } catch (Throwable e) {}
            if (stats_info != null) { try { stats_info.setValue(statsText()); } catch (Throwable e) {} }
            log("Cleaned " + formatSize(r.bytes) + " - " + label, null);
        } else {
            run_locked++;
            log("Could not remove dnd for " + label + " - files are in use (the torrent is seeding). On Windows this folder can only be deleted once the torrent stops; it will be cleaned automatically then.", null);
        }
    }

    /** Update the "last run" line next to the Clean now button (manual sweeps only). */
    private void updateLastResult() {
        if (last_result == null) return;
        String msg;
        if (val(dry_run, false)) {
            msg = (run_dry > 0)
                ? resMsg("dndcleaner.result.dryrun", "Dry run: would free {1} in {0} folder(s)", String.valueOf(run_dry), formatSize(run_drybytes))
                : resMsg("dndcleaner.result.dryrun_none", "Dry run: nothing to clean");
        } else {
            String cleaned = (run_cleaned > 0)
                ? resMsg("dndcleaner.result.cleaned", "Cleaned {0} folder(s), freed {1}", String.valueOf(run_cleaned), formatSize(run_bytes)) : null;
            String locked = (run_locked > 0)
                ? resMsg("dndcleaner.result.locked", "{0} folder(s) in use (seeding) - cleaned when the torrent stops", String.valueOf(run_locked)) : null;
            if (cleaned != null && locked != null) msg = cleaned + "; " + locked;
            else if (cleaned != null)              msg = cleaned;
            else if (locked != null)               msg = locked;
            else                                   msg = resMsg("dndcleaner.result.nothing", "Nothing to clean");
        }
        try { last_result.setValue(msg); } catch (Throwable e) {}
    }

    /** Localised message with {0},{1}... substitution; falls back to the English default. */
    private String resMsg(String key, String fallback, String... subs) {
        String t = null;
        try { t = plugin_interface.getUtilities().getLocaleUtilities().getLocalisedMessageText(key); } catch (Throwable e) {}
        if (t == null || t.length() == 0 || t.equals(key) || (t.startsWith("!") && t.endsWith("!"))) t = fallback;
        for (int i = 0; i < subs.length; i++) t = t.replace("{" + i + "}", subs[i]);
        return t;
    }

    // ----------------------------------------------------------------- util

    private static boolean val(BooleanParameter p, boolean def) { return (p != null) ? p.getValue() : def; }
    private static int     val(IntParameter     p, int def)     { return (p != null) ? p.getValue() : def; }
    private static String  val(StringParameter  p, String def)  { return (p != null) ? p.getValue() : def; }

    private void log(String msg) { LoggerChannel c = channel; if (c != null) c.log(msg); }
    private void log(String msg, Throwable t) {
        LoggerChannel c = channel;
        if (c == null) return;
        if (t != null) c.log(msg, t); else c.log(msg);
    }

    static String formatSize(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(Locale.US, "%.2f MB", bytes / (double) (1L << 20));
        if (bytes >= 1L << 10) return String.format(Locale.US, "%.2f KB", bytes / (double) (1L << 10));
        return bytes + " B";
    }
}
