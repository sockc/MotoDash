#!/usr/bin/env python3
import json, pathlib, sys
from history import verify,sdk_meta,sha,require
root=pathlib.Path(sys.argv[1]);cert=sys.argv[2];commit=sys.argv[3]
if len(sys.argv)>4 and sys.argv[4]=="produce":
    verify(root/"app.apk",{"version_code":171},"0.38-rc2",cert)
    test=sdk_meta(root/"test.apk");require(test["package"]=="com.sockc.motodash.test" and test["cert"]==cert,"bad test APK signer/package")
    (root/"provenance.json").write_text(json.dumps({"commit":commit,"cert":cert,"app":sha(root/"app.apk"),"test":sha(root/"test.apk")},indent=2)+"\n")
else:
    p=json.loads((root/"provenance.json").read_text())
    require(p=={"commit":commit,"cert":cert,"app":sha(root/"app.apk"),"test":sha(root/"test.apk")},"current APK provenance check failed")
    verify(root/"app.apk",{"version_code":171},"0.38-rc2",cert)
    test=sdk_meta(root/"test.apk");require(test["package"]=="com.sockc.motodash.test" and test["cert"]==cert,"bad test APK signer/package")
