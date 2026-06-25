# Changelog

## 1.0
- Initial release.
- Cleans `active/<hash>/dnd` folders left by de-selected ("do not download") files.
- Triggers: on torrent stop, periodic background scan, and manual "Clean now".
- Also removes orphaned dnd folders (remove-from-list keep-data).
- Safety: never touches actively downloading torrents; seeding opt-in only;
  never deletes `<hash>.dat` / `.bak` state files; settle delay vs. in-flight moves;
  dry-run mode; never follows symbolic links when deleting.
- "Also clean orphaned folders" option (default on) to disable cleaning of dnd for hashes no longer in your download list.
- Localizations: English, Russian, Spanish.
- Verified loading + cleaning (manual and scheduled) inside a live headless BiglyBT core.
- Live network demo (opt-in, not in CI) verifying the seeding rules against three real
  Internet Archive torrents: default leaves seeding dnd folders alone, opt-in removes
  every one. See `test/integration/NetworkDemoIT.java`.
