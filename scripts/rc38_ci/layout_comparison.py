#!/usr/bin/env python3
"""Pair unmodified real emulator renders with the exact accepted RC2 CI artifact."""
import argparse, hashlib, html, json, pathlib, struct, tempfile, zipfile
from history import MANIFEST, accepted_artifact, verified_archive, require, sha

SCENES="OFFLINE READY RIDE_0 RIDE_10 RIDE_30 RIDE_50 RIDE_80 CHARGING PAUSED FULL CLOUD_CHARGE CLOUD_STALE STALE AA_RIDE LIGHT NARROW-LARGE-FONT".split()
PIN=MANIFEST["cache_runs"][0]
NAME="v0.38-rc2-fullscreen-render-performance"
def png(path):
    b=path.read_bytes()
    require(b[:8]==b"\x89PNG\r\n\x1a\n" and b[-8:]==b"IEND\xaeB\x60\x82","invalid PNG: "+str(path))
    width,height=struct.unpack(">II",b[16:24])
    require(min(width,height)>=200,"undersized emulator render")
    return dict(width=width,height=height,sha256=sha(path))

def extract_baseline(archive,output):
    require(sha(archive)==PIN["artifacts"][NAME]["digest"].split(":")[1],"RC2 archive SHA-256 mismatch")
    output.mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(archive) as z:
        require(len(z.namelist())==len(set(z.namelist())),"duplicate RC2 entries")
        result={}
        for scene in SCENES:
            n=f"RC38RC2-{scene}.png"
            p=output/n
            p.write_bytes(z.read(n))
            result[scene]=png(p)
    return result

def main():
    p=argparse.ArgumentParser()
    p.add_argument("render_dir",type=pathlib.Path)
    p.add_argument("--baseline-archive",type=pathlib.Path,help="Local archive from pinned RC2 GitHub artifact, same digest required")
    p.add_argument("--baseline-only",action="store_true",help="Verify only archived RC2 real frames, never fabricate RC3")
    args=p.parse_args()
    out=args.render_dir/"layout-comparison";out.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory() as d:
        archive=args.baseline_archive
        if archive is None:
            a=accepted_artifact(PIN,NAME)
            archive=pathlib.Path(d)/"rc2.zip"
            verified_archive(a,archive)
        before=extract_baseline(archive,out/"rc2")
    evidence=dict(source="Actual Android API35 emulator screenshots from accepted RC2 CI",commit=PIN["sha"],run=PIN["run_id"],artifact=PIN["artifacts"][NAME],baseline=before,comparison_status="RC2_BASELINE_ONLY" if args.baseline_only else "REAL_EMULATOR_PAIRS")
    if not args.baseline_only:
        # Device's legacy screenshot filename remains stable; RC3 output copied verbatim.
        r3=out/"rc3";r3.mkdir(exist_ok=True)
        pairs={}
        for scene in SCENES:
            legacy=args.render_dir/f"RC38RC2-{scene}.png"
            modern=args.render_dir/f"RC38RC3-{scene}.png"
            require(legacy.exists()!=modern.exists(),"expected exactly one RC3 scene path")
            source=modern if modern.exists() else legacy
            dest=r3/f"RC38RC3-{scene}.png"
            dest.write_bytes(source.read_bytes())
            after=png(dest)
            pairs[scene]=dict(rc2=before[scene],rc3=after,same_pixel_dimensions=before[scene]["width"]==after["width"] and before[scene]["height"]==after["height"])
        evidence["pairs"]=pairs
        rows="".join(f'<h2>{html.escape(scene)}</h2><div class="pair"><figure><img src="rc2/RC38RC2-{scene}.png"><figcaption>Accepted RC2</figcaption></figure><figure><img src="rc3/RC38RC3-{scene}.png"><figcaption>Actual RC3</figcaption></figure></div>' for scene in SCENES)
        (out/"index.html").write_text('<!doctype html><meta charset="utf-8"><title>RC2 / RC3 actual emulator layout comparison</title><style>body{background:#111;color:#eee;font:16px sans-serif;padding:20px}.pair{display:grid;grid-template-columns:1fr 1fr;gap:12px}figure{margin:0}img{width:100%;height:auto}h2{font-size:18px}</style><h1>Actual emulator renders: RC2 vs RC3</h1><p>Original PNG bytes; no synthesized or rescaled image files. Screenshots show simulator fixtures, not real-world vehicle tests.</p>'+rows,encoding="utf-8")
    (out/"provenance.json").write_text(json.dumps(evidence,indent=2)+"\n")
    print("Verified RC2 archive and",len(before),"actual baseline screenshots; status",evidence["comparison_status"])
if __name__=="__main__":main()
