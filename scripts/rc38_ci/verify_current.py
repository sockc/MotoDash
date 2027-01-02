#!/usr/bin/env python3
import json, pathlib, sys
from history import verify,sdk_meta,sha,require,resign
root=pathlib.Path(sys.argv[1]);cert=sys.argv[2];commit=sys.argv[3]
if len(sys.argv)>4 and sys.argv[4]=="prepare":
    built=pathlib.Path(sys.argv[5]); key=pathlib.Path(sys.argv[6])
    original_app=built/"debug/app-debug.apk"
    original_test=built/"androidTest/debug/app-debug-androidTest.apk"
    original=verify(original_app,{"version_code":173},"0.38-rc3.1")
    test=sdk_meta(original_test)
    require(test["package"]=="com.sockc.motodash.test","bad local test APK package")
    # An explicit common signer is required regardless of AGP's debug home.
    # Authenticate the fresh local build identities before re-signing them.
    resign(original_app,root/"app.apk",key)
    resign(original_test,root/"test.apk",key)
    (root/"source-apk-provenance.json").write_text(json.dumps({
        "commit":commit,"app_sha256":sha(original_app),"app_cert":original["cert"],
        "test_sha256":sha(original_test),"test_cert":test["cert"]},indent=2)+"\n")
if len(sys.argv)>4 and sys.argv[4] in ("prepare","produce"):
    verify(root/"app.apk",{"version_code":173},"0.38-rc3.1",cert)
    test=sdk_meta(root/"test.apk");require(test["package"]=="com.sockc.motodash.test" and test["cert"]==cert,"bad test APK signer/package")
    (root/"provenance.json").write_text(json.dumps({"commit":commit,"cert":cert,"app":sha(root/"app.apk"),"test":sha(root/"test.apk")},indent=2)+"\n")
else:
    p=json.loads((root/"provenance.json").read_text())
    require(p=={"commit":commit,"cert":cert,"app":sha(root/"app.apk"),"test":sha(root/"test.apk")},"current APK provenance check failed")
    verify(root/"app.apk",{"version_code":173},"0.38-rc3.1",cert)
    test=sdk_meta(root/"test.apk");require(test["package"]=="com.sockc.motodash.test" and test["cert"]==cert,"bad test APK signer/package")
