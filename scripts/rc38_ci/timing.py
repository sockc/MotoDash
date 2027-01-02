#!/usr/bin/env python3
"""Actual GitHub timestamps; not a claimed runtime for a workflow still running."""
import datetime as dt,json,os,pathlib,subprocess
def api(path):return json.loads(subprocess.check_output(["gh","api","repos/"+os.environ["GITHUB_REPOSITORY"]+"/"+path],text=True))
def stamp(value): return dt.datetime.fromisoformat(value.replace("Z","+00:00"))
def seconds(a,b):return round((stamp(b)-stamp(a)).total_seconds(),2) if a and b else None
def report(rid):
    data=api(f"actions/runs/{rid}/jobs?per_page=100")
    jobs=[j for j in data["jobs"] if j["name"]!="ci-timing"]
    rows=[]
    for j in jobs:
        rows.append(dict(id=j["id"],name=j["name"],conclusion=j["conclusion"],seconds=seconds(j["started_at"],j["completed_at"]),steps=[dict(name=s["name"],seconds=seconds(s.get("started_at"),s.get("completed_at")),conclusion=s.get("conclusion")) for s in j.get("steps",[])]))
    complete=all(j["completed_at"] for j in jobs)
    return dict(run_id=rid,all_jobs_completed=complete,gate_wall_seconds=seconds(min(j["started_at"] for j in jobs if j["started_at"]),max(j["completed_at"] for j in jobs if j["completed_at"])) if complete else None,runner_seconds=sum(x["seconds"] or 0 for x in rows),jobs=rows)
before=report(53271701718);after=report(int(os.environ["GITHUB_RUN_ID"]))
change=None if not (before["gate_wall_seconds"] and after["gate_wall_seconds"]) else round(before["gate_wall_seconds"]-after["gate_wall_seconds"],2)
r=dict(baseline=before,current=after,gate_wall_seconds_saved=change,notes="Observed earliest job start to final CI gate completion, excludes timing-report job; runner seconds are separate from elapsed wall time. Failed/skipped gates not equivalent acceptance.")
pathlib.Path("ci-timing.json").write_text(json.dumps(r,indent=2)+"\n")
print(json.dumps({k:v for k,v in r.items() if k not in ("baseline","current")},indent=2))
