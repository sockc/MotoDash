#!/usr/bin/env python3
"""Verify every exact history APK and its current-run provenance before installation."""
import json, pathlib, sys, os
from history import MANIFEST, verify, version_from_source, require, sha
root=pathlib.Path(sys.argv[1]);cert=sys.argv[2]
for row in MANIFEST["baselines"]:
    path=root/row["name"]
    p=json.loads((path/"provenance.json").read_text())
    require(p["build_run"]==int(os.environ["GITHUB_RUN_ID"]) and p["build_commit"]==os.environ["GITHUB_SHA"] and p["source_sha"]==row["sha"] and p["raw_sha256"]==sha(path/"app.apk"), "historical artifact identity mismatch")
    verify(path/"app.apk",row,version_from_source(row),cert)
    print(row["name"], p["raw_sha256"],p["origin"])
