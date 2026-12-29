# V0.35 Asset Smart RC8.1 (97)
Final closed candidate hardening after Build96's 72-test automated pass.
- Original BMS log fingerprint/JSON keys can exceed 512 characters. Preserve
  the full original identity up to the backup codec's 8192-character bound.
- Complete vehicle odometer and battery profile fields (nominal energy,
  parallel count, production/enable dates); explicitly select discovered
  hardware for filling a local asset form, never automatically bind.
- Empty unused assets can be deleted only with no lifecycle except creation,
  no selected/linked/owned/configured history. Preserve immutable CREATE /
  DELETE_EMPTY event and tombstone, forbid UUID reuse, replay backup exactly.
  Every previously used asset remains archive-only.
- Battery aggregate health includes retained cell samples across scopes.
- The original Build91/Build92 Smart BLE code, protocols, history and fixed
  signing remain the reference. No runtime activation. The on-device asset
  preflight remains in advanced diagnostics.
