#!/usr/bin/env python3
"""Resolve exact historical debug APKs. No release keys, cache restores or arbitrary URLs."""
import argparse, contextlib, hashlib, json, os, pathlib, re, shutil, subprocess, tempfile, time, zipfile

ROOT = pathlib.Path(__file__).resolve().parent
MANIFEST = json.loads((ROOT / "history.json").read_text())
PKG = "com.sockc.motodash"
SDK = pathlib.Path(os.environ.get("ANDROID_HOME", "/usr/local/lib/android/sdk")) / "build-tools/35.0.0"
def run(*args): return subprocess.check_output([str(x) for x in args], text=True)
def sha(path):
    with path.open("rb") as f: return hashlib.file_digest(f, "sha256").hexdigest()
def require(value, label):
    if not value: raise ValueError(label)
def sdk_meta(apk):
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$", run(SDK/"apksigner", "verify", "--print-certs", apk), re.M|re.I)
    require(len(certs)==1, "expected one APK signer")
    badging = run(SDK/"aapt","dump","badging",apk)
    m = re.search(r"package: name='([^']+)' versionCode='(\d*)' versionName='([^']*)'", badging)
    require(m is not None, "missing package/version")
    return dict(package=m[1],version_code=int(m[2]) if m[2] else None,version_name=m[3],cert=certs[0].lower(),debuggable="application-debuggable" in badging)
def version_from_source(row):
    s=run("git","show",row["sha"]+":app/build.gradle.kts")
    version=re.search(r'versionName\s*=\s*"([^"]+)"',s)
    code=re.search(r'versionCode\s*=\s*(\d+)',s)
    require(version and code and int(code[1])==row["version_code"] and version[1]==row["version_name"], "source version mismatch")
    return version[1]
def verify(apk,row,version,cert=None):
    meta=sdk_meta(apk)
    require(meta["package"]==PKG and meta["version_code"]==row["version_code"] and meta["version_name"]==version and meta["debuggable"], "historical package, version or debug mismatch")
    if cert: require(meta["cert"]==cert,"APK signer mismatch")
    return meta
def github(endpoint):
    return json.loads(run("gh","api","repos/"+os.environ["GITHUB_REPOSITORY"]+"/"+endpoint))
def accepted_artifact(pin,name):
    """Strictly pin archive identity and successful in-repository run."""
    rid=int(pin["run_id"])
    r=github(f"actions/runs/{rid}")
    require(r["head_sha"]==pin["sha"] and r["path"]==pin["workflow"] and r["status"]=="completed" and r["conclusion"]=="success","accepted artifact run mismatch")
    run("git","merge-base","--is-ancestor",pin["sha"],"HEAD")
    require(r["head_repository"]["full_name"].lower()==os.environ["GITHUB_REPOSITORY"].lower(),"artifact fork rejected")
    matches=[a for a in github(f"actions/runs/{rid}/artifacts?per_page=100")["artifacts"] if a["name"]==name and not a["expired"]]
    require(len(matches)==1,"missing unique accepted artifact")
    a=matches[0]; expected=pin["artifacts"][name]
    require(a["id"]==expected["id"] and a.get("digest")==expected["digest"],"pinned artifact ID/digest mismatch")
    require(a["workflow_run"]["id"]==rid and a["workflow_run"]["head_sha"]==pin["sha"],"artifact source mismatch")
    return a

def verified_archive(a,archive):
    """Within a job download each shard archive once; recheck raw digest on reuse."""
    expected=a.get("digest") or ""
    require(re.fullmatch(r"sha256:[0-9a-f]{64}",expected),"archive digest unavailable")
    if archive.exists() and sha(archive)!=expected.split(":")[1]:
        archive.unlink()
    if not archive.exists():
        try:
            with archive.open("wb") as f:
                subprocess.run(["gh","api",f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/artifacts/{a['id']}/zip"],stdout=f,check=True)
            require(sha(archive)==expected.split(":")[1],"artifact archive digest mismatch")
        except BaseException:
            archive.unlink(missing_ok=True)
            raise
    require(sha(archive)==expected.split(":")[1],"artifact archive digest mismatch")

def cache_current(pin,row,version,destination,meta_file,archive_dir=None):
    """Accepted RC2 current app/test artifact is not a history shard."""
    require(row["sha"]==pin["sha"] and row["accepted_run"]==pin["run_id"],"current artifact source mismatch")
    a=accepted_artifact(pin,"rc38-rc2-current-debug-test")
    with (tempfile.TemporaryDirectory() if archive_dir is None else contextlib.nullcontext(str(archive_dir))) as tmp:
        archive=pathlib.Path(tmp)/f"{a['id']}.zip"
        verified_archive(a,archive)
        with zipfile.ZipFile(archive) as z:
            allowed={"app.apk","test.apk","provenance.json","source-apk-provenance.json"}
            require(len(z.namelist())==len(set(z.namelist())) and set(z.namelist())==allowed,"unexpected current archive layout")
            proof=json.loads(z.read("provenance.json"))
            source_proof=json.loads(z.read("source-apk-provenance.json"))
            require(proof["commit"]==row["sha"] and source_proof["commit"]==row["sha"],"current source mismatch")
            require(re.fullmatch(r"[0-9a-f]{64}",proof["cert"]),"bad original debug signer")
            with z.open("app.apk") as src,destination.open("wb") as dst: shutil.copyfileobj(src,dst)
            require(proof["app"]==sha(destination),"current raw APK digest mismatch")
            verify(destination,row,version,proof["cert"])
            # The accepted app/test pair is bound to the same original signer.
            import hashlib
            with z.open("test.apk") as test_stream:
                require(hashlib.file_digest(test_stream,"sha256").hexdigest()==proof["test"],"current test APK digest mismatch")
            # Inspect the test APK's embedded signer as well, rather than merely its hash.
            with tempfile.TemporaryDirectory() as test_dir:
                test_path=pathlib.Path(test_dir)/"test.apk"
                with z.open("test.apk") as src,test_path.open("wb") as dst: shutil.copyfileobj(src,dst)
                test_meta=sdk_meta(test_path)
                require(test_meta["package"]=="com.sockc.motodash.test" and test_meta["cert"]==proof["cert"],"current test APK identity mismatch")
            meta_file.write_text(json.dumps(proof))
    return {"kind":"accepted-current-debug","run":pin["run_id"],"artifact":a["id"],"sha256":proof["app"],"cert":proof["cert"]}

def cache_candidate(pin,row,version,destination,meta_file,archive_dir=None):
    if row["name"]=="rc38-2-upgrade":
        return cache_current(pin,row,version,destination,meta_file,archive_dir)
    """Only operator-pinned successful workflow commits may provide cache material."""
    rid=int(pin["run_id"]); r=github(f"actions/runs/{rid}")
    require(r["head_sha"]==pin["sha"] and r["path"]==pin["workflow"] and r["status"]=="completed", "cache run identity/acceptance mismatch")
    # A separately pinned successful historical build shard may be reused
    # even if the candidate later failed an unrelated UI test. This never
    # accepts a failed candidate or substitutes it for an accepted old source.
    # The original version's independently accepted CI remains mandatory in main().
    if r["conclusion"]!="success":
        jid=(pin.get("history_jobs") or {}).get(str(row["shard"]))
        require(jid is not None,"cache run failed without exact successful history-job pin")
        job=github(f"actions/jobs/{int(jid)}")
        require(job["id"]==jid and job["run_id"]==rid and job["head_sha"]==pin["sha"] and
                job["name"]==f"history ({row['shard']})" and job["status"]=="completed" and job["conclusion"]=="success",
                "cache history-job identity/acceptance mismatch")
        require(any("upload-artifact" in step["name"] and step["conclusion"]=="success" for step in job.get("steps",[])),
                "cache shard upload was not accepted")
    run("git","merge-base","--is-ancestor",pin["sha"],"HEAD")
    require(r["head_repository"]["full_name"].lower()==os.environ["GITHUB_REPOSITORY"].lower(),"cache fork rejected")
    artifacts=github(f"actions/runs/{rid}/artifacts?per_page=100")["artifacts"]
    name=f"history-cache-shard-{row['shard']}"
    matches=[a for a in artifacts if a["name"]==name and not a["expired"]]
    require(len(matches)==1,"missing unique cache artifact")
    a=matches[0]; aid=a["id"]
    if pin.get("artifacts"):
        expected=pin["artifacts"][name]
        require(aid==expected["id"] and a.get("digest")==expected["digest"],"pinned historical artifact ID/digest mismatch")
    require(a["workflow_run"]["id"]==rid and a["workflow_run"]["head_sha"]==pin["sha"],"artifact source mismatch")
    require(re.fullmatch(r"sha256:[0-9a-f]{64}",(a.get("digest") or "")),"archive digest unavailable")
    with (tempfile.TemporaryDirectory() if archive_dir is None else contextlib.nullcontext(str(archive_dir))) as tmp:
        archive=pathlib.Path(tmp)/f"{aid}.zip"
        verified_archive(a,archive)
        with zipfile.ZipFile(archive) as z:
            prefix=row["name"]+"/"
            # Verify the exact artifact layout, including the optional v4
            # app.apk.idsig companion emitted by earlier apksigner runs.
            # Never extract or install the sidecar. Embedded APK signature,
            # archived provenance and raw APK hash remain mandatory.
            allowed={r["name"]+"/"+f for r in MANIFEST["baselines"] if r["shard"]==row["shard"]
                     for f in ("","app.apk","app.apk.idsig","provenance.json")}
            require(len(z.namelist())==len(set(z.namelist())) and set(z.namelist())<=allowed,"unexpected cache archive layout")
            for name,path in [("app.apk",destination),("provenance.json",meta_file)]:
                with z.open(prefix+name) as src,path.open("wb") as dst: shutil.copyfileobj(src,dst)
    p=json.loads(meta_file.read_text())
    require(p["source_sha"]==row["sha"] and p["build_run"]==rid and p["build_commit"]==pin["sha"] and p["raw_sha256"]==sha(destination),"cache provenance/raw APK digest mismatch")
    verify(destination,row,version,p["cert"])
    return {"run":rid,"artifact":aid,"sha256":p["raw_sha256"],"cert":p["cert"]}
def resign(source,destination,keystore):
    subprocess.run([SDK/"apksigner","sign","--v4-signing-enabled","false","--ks",keystore,"--ks-pass","pass:android","--key-pass","pass:android","--ks-key-alias","androiddebugkey","--out",destination,source],check=True)
def main():
    p=argparse.ArgumentParser();p.add_argument("--shard",type=int,required=True);p.add_argument("--out",type=pathlib.Path,required=True);p.add_argument("--keystore",type=pathlib.Path,required=True);p.add_argument("--cert",required=True);args=p.parse_args()
    require(re.fullmatch(r"[0-9a-f]{64}",args.cert),"missing expected CI debug cert")
    archive_dir=tempfile.TemporaryDirectory(prefix="motodash-verified-archives-")
    for row in MANIFEST["baselines"]:
        if row["shard"]!=args.shard: continue
        start=time.monotonic(); version=version_from_source(row)
        accepted=github(f"actions/runs/{row['accepted_run']}")
        require(accepted["head_sha"]==row["sha"] and accepted["conclusion"]=="success" and accepted["status"]=="completed","historical acceptance identity mismatch")
        run("git","merge-base","--is-ancestor",row["sha"],"HEAD")
        out=args.out/row["name"];out.mkdir(parents=True,exist_ok=True)
        source=out/"input.apk"; meta=out/"cache.json"; dest=out/"app.apk"
        origin=None
        for pin in MANIFEST["cache_runs"]:
            try:
                origin=cache_candidate(pin,row,version,source,meta,pathlib.Path(archive_dir.name))
                print(f"Verified cache hit {row['name']} {origin}",flush=True)
                break
            except (ValueError,KeyError,IndexError,TypeError,subprocess.CalledProcessError,OSError,zipfile.BadZipFile) as e:
                print(f"Cache rejected {row['name']}: {e}; rebuild exact source if no other pin",flush=True)
                source.unlink(missing_ok=True);meta.unlink(missing_ok=True)
        if origin:
            try:
                resign(source,dest,args.keystore)
                verify(dest,row,version,args.cert)
            except (ValueError,subprocess.CalledProcessError,OSError) as e:
                print(f"Cache re-sign rejected {row['name']}: {e}; rebuilding exact source",flush=True)
                dest.unlink(missing_ok=True); origin=None
        if not origin:
            with tempfile.TemporaryDirectory(prefix="motodash-historical-") as tmp:
                work=pathlib.Path(tmp)/"tree"
                subprocess.run(["git","worktree","add","--detach",work,row["sha"]],check=True)
                try:
                    require(run("git","-C",work,"rev-parse","HEAD").strip()==row["sha"],"exact checked-out commit mismatch")
                    subprocess.run(["gradle","--no-daemon","-p",work,":app:assembleDebug"],check=True)
                    built=work/"app/build/outputs/apk/debug/app-debug.apk"
                    # AGP's Android user-home/debug key selection differs across runners.
                    # Verify the exact checked-out debug build first, then explicitly
                    # sign with the disposable overlay key. Never use the release APK/key.
                    raw=verify(built,row,version)
                    origin={"kind":"exact-source-build","input_sha256":sha(built),"input_cert":raw["cert"]}
                    resign(built,dest,args.keystore)
                finally:
                    subprocess.run(["git","worktree","remove","--force",work],check=True)
        validated=verify(dest,row,version,args.cert)
        source.unlink(missing_ok=True);meta.unlink(missing_ok=True)
        proof=dict(schema=1,source_sha=row["sha"],build_run=int(os.environ["GITHUB_RUN_ID"]),build_commit=os.environ["GITHUB_SHA"],raw_sha256=sha(dest),seconds=round(time.monotonic()-start,3),origin=origin or "exact-source-build",**validated)
        (out/"provenance.json").write_text(json.dumps(proof,indent=2)+"\n")
        print(json.dumps(proof),flush=True)
    archive_dir.cleanup()
if __name__=="__main__":main()
