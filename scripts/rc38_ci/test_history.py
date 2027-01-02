"""Local fail-closed cache/identity contract tests; no network or APK SDK required."""
import hashlib, io, json, os, pathlib, tempfile, unittest, zipfile
from unittest.mock import patch
import history
ROW=history.MANIFEST["baselines"][0]
CERT="1"*64
COMMIT="2"*40
RUN=123
APK=b"fixture debug apk"
META=dict(package=history.PKG,version_code=ROW["version_code"],version_name=ROW["version_name"],cert=CERT,debuggable=True)
PIN=dict(run_id=RUN,sha=COMMIT,workflow=".github/workflows/v0.38-rc2.yml")
class HistoryTests(unittest.TestCase):
    def test_all_exact_versions(self):
        rows=history.MANIFEST["baselines"]
        self.assertEqual([r["version_code"] for r in rows],[91,142,157,*range(159,172)])
        self.assertEqual(len({r["sha"] for r in rows}),16)
        self.assertEqual(set(r["shard"] for r in rows),{0,1,2,3})
        self.assertTrue(all(len(r["sha"])==40 and r["accepted_run"] for r in rows))
    def test_verify_rejects_untrusted_identity(self):
        with patch.object(history,"sdk_meta",return_value=META):
            history.verify("irrelevant",ROW,ROW["version_name"],CERT)
        for k,v in [("package","other"),("version_code",999),("version_name","bad"),("debuggable",False),("cert","f"*64)]:
            with patch.object(history,"sdk_meta",return_value={**META,k:v}),self.assertRaises(ValueError):
                history.verify("irrelevant",ROW,ROW["version_name"],CERT)
    def test_test_apk_optional_version_only(self):
        # Android test APKs may omit version metadata; historical application APKs may not.
        with patch.object(history,"run",side_effect=["Signer #1 certificate SHA-256 digest: "+CERT+"\n","package: name='com.sockc.motodash.test' versionCode='' versionName=''\napplication-debuggable\n"]), self.assertRaises(ValueError):
            history.verify("irrelevant",ROW,ROW["version_name"],CERT)
        with patch.object(history,"run",side_effect=["Signer #1 certificate SHA-256 digest: "+CERT+"\n","package: name='com.sockc.motodash.test' versionCode='' versionName=''\napplication-debuggable\n"]):
            self.assertIsNone(history.sdk_meta("irrelevant")["version_code"])
    def fixture(self, tamper_proof=None, tamper_archive=False, wrong_run=False, shard_pin=False, failed_shard=False,idsig=False,unexpected=False):
        proof=dict(source_sha=ROW["sha"],build_run=RUN,build_commit=COMMIT,raw_sha256=hashlib.sha256(APK).hexdigest(),cert=CERT)
        if tamper_proof: proof.update(tamper_proof)
        blob=io.BytesIO()
        with zipfile.ZipFile(blob,"w") as z:
            z.writestr(ROW["name"]+"/app.apk",APK)
            z.writestr(ROW["name"]+"/provenance.json",json.dumps(proof))
            if idsig:z.writestr(ROW["name"]+"/app.apk.idsig",b"optional v4 metadata, not input")
            if unexpected:z.writestr(ROW["name"]+"/unexpected.apk",b"must reject")
        raw=blob.getvalue()
        run=dict(head_sha=COMMIT,path=PIN["workflow"],status="completed",conclusion="failure" if wrong_run else "success",head_repository={"full_name":"sockc/MotoDash"})
        artifact=dict(name=f"history-cache-shard-{ROW['shard']}",id=99,expired=False,workflow_run={"id":RUN,"head_sha":COMMIT},digest="sha256:"+hashlib.sha256(raw).hexdigest())
        pin={**PIN}
        job_id=456
        if shard_pin:pin["history_jobs"]={str(ROW["shard"]):job_id}
        def api(endpoint):
            if "artifacts" in endpoint:return {"artifacts":[artifact]}
            if "actions/jobs/" in endpoint:return dict(id=job_id,run_id=RUN,head_sha=COMMIT,name=f"history ({ROW['shard']})",status="completed",conclusion="failure" if failed_shard else "success",steps=[{"name":"Run actions/upload-artifact@v4","conclusion":"success"}])
            return run
        def download(*args,**kwargs):kwargs["stdout"].write(raw+(b"x" if tamper_archive else b""))
        with tempfile.TemporaryDirectory() as tmp,patch.dict(os.environ,{"GITHUB_REPOSITORY":"sockc/MotoDash"}),patch.object(history,"github",side_effect=api),patch.object(history,"run"),patch.object(history.subprocess,"run",side_effect=download),patch.object(history,"sdk_meta",return_value=META):
            root=pathlib.Path(tmp)
            return history.cache_candidate(pin,ROW,ROW["version_name"],root/"apk",root/"meta")
    def test_verified_cache(self):
        self.assertEqual(self.fixture()["artifact"],99)
    def test_corrupt_raw_hash_rejected(self):
        with self.assertRaises(ValueError):self.fixture(tamper_proof={"raw_sha256":"a"*64})
    def test_wrong_source_rejected(self):
        with self.assertRaises(ValueError):self.fixture(tamper_proof={"source_sha":"a"*40})
    def test_failed_run_rejected(self):
        with self.assertRaises(ValueError):self.fixture(wrong_run=True)
    def test_failed_candidate_successful_exact_history_shard_only(self):
        self.assertEqual(self.fixture(wrong_run=True,shard_pin=True)["artifact"],99)
        with self.assertRaises(ValueError):self.fixture(wrong_run=True,shard_pin=True,failed_shard=True)
    def test_real_v4_zip_layout_preserves_fail_closed_whitelist(self):
        self.assertEqual(self.fixture(idsig=True)["artifact"],99)
        with self.assertRaises(ValueError):self.fixture(unexpected=True)
    def test_corrupt_archive_rejected(self):
        with self.assertRaises(ValueError):self.fixture(tamper_archive=True)
    def current_fixture(self,change=None,wrong_test_signer=False):
        row=history.MANIFEST["baselines"][-1]
        pin=history.MANIFEST["cache_runs"][0]
        app=b"accepted rc2 debug app";test=b"accepted rc2 test app"
        proof=dict(commit=row["sha"],cert=CERT,app=hashlib.sha256(app).hexdigest(),test=hashlib.sha256(test).hexdigest())
        if change:proof.update(change)
        blob=io.BytesIO()
        with zipfile.ZipFile(blob,"w") as z:
            z.writestr("app.apk",app);z.writestr("test.apk",test)
            z.writestr("provenance.json",json.dumps(proof))
            z.writestr("source-apk-provenance.json",json.dumps({"commit":row["sha"]}))
        raw=blob.getvalue();artifact={"id":101,"digest":"sha256:"+hashlib.sha256(raw).hexdigest()}
        meta=dict(package=history.PKG,version_code=171,version_name="0.38-rc2",cert=CERT,debuggable=True)
        test_meta=dict(package="com.sockc.motodash.test",version_code=None,version_name="",cert=("f"*64 if wrong_test_signer else CERT),debuggable=True)
        with tempfile.TemporaryDirectory() as tmp,patch.object(history,"accepted_artifact",return_value=artifact),patch.object(history,"sdk_meta",side_effect=[meta,test_meta]):
            root=pathlib.Path(tmp)
            (root/"101.zip").write_bytes(raw)
            # Existing verified archive path must not redownload.
            with patch.object(history.subprocess,"run",side_effect=AssertionError("unexpected duplicate download")):
                return history.cache_current(pin,row,row["version_name"],root/"app.apk",root/"meta.json",root)
    def test_accepted_rc2_current_debug_archive(self):
        self.assertEqual(self.current_fixture()["kind"],"accepted-current-debug")
    def test_accepted_rc2_current_debug_rejects_raw_hash_and_signer(self):
        for change in ({"app":"f"*64},{"test":"f"*64},{"commit":"f"*40}):
            with self.assertRaises(ValueError):self.current_fixture(change)
        with self.assertRaises(ValueError):self.current_fixture(wrong_test_signer=True)
if __name__=="__main__":unittest.main()
