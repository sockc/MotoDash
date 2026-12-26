"""Check actual Kotlin SQL migrations and backup schema alignment on SQLite."""
from pathlib import Path
import re, sqlite3
base=Path("app/src/main/java/com/sockc/motodash")
def statements(name): return re.findall(r'db\.execSQL\("([^"]+)"\)', (base/name).read_text())
s=statements("SessionStore.kt")
new=next(x for x in s if x.startswith("CREATE TABLE sessions"))
alters=[x for x in s if x.startswith("ALTER TABLE sessions")]
points=next(x for x in s if x.startswith("CREATE TABLE points"))
old=new.split(",discharge_ah REAL")[0]+")"
row=("id","pack","RIDE",1,2,60.,1.,25.,2.,.03,90,89,8,24,40.,0)
fresh=sqlite3.connect(":memory:")
fresh.execute(new)
oldpoints=points.replace(",at REAL,voltage REAL,current REAL,power REAL,speed REAL,soc REAL,remaining REAL","")
point_alters=[x for x in s if x.startswith("ALTER TABLE points")]
for version in (1,2,3,4):
    db=sqlite3.connect(":memory:")
    db.execute(old)
    db.execute(oldpoints)
    db.execute("INSERT INTO sessions VALUES ("+",".join("?"*16)+")",row)
    db.execute("INSERT INTO points VALUES ('id',15,8,24)")
    if version>=2:
        db.execute(alters[0])
        db.execute("UPDATE sessions SET discharge_ah=0.5")
    if version>=3:
        for alter in alters[1:6]: db.execute(alter)
    if version==4:
        for alter in alters[6:-1]: db.execute(alter)
        for alter in point_alters: db.execute(alter)
        db.execute(alters[-1])
    else:
        for alter in alters[(0 if version==1 else 1 if version==2 else 6):]: db.execute(alter)
        for alter in point_alters: db.execute(alter)
    assert db.execute("SELECT * FROM sessions").fetchone()==row+((0.5 if version>=2 else None),)+(None,)*9+(0,None)
    assert db.execute("SELECT * FROM points").fetchone()==("id",15,8,24)+(None,)*7
    assert db.execute("PRAGMA table_info(sessions)").fetchall()==fresh.execute("PRAGMA table_info(sessions)").fetchall()
cols,types=re.search(r'val sessions=Table\("sessions","([^"]+)"\.split\(" "\),"([^"]+)"\)',(base/"LocalBackup.kt").read_text()).groups()
assert cols.split()==[r[1] for r in fresh.execute("PRAGMA table_info(sessions)")]
assert len(types)==28
fresh.execute(points)
assert db.execute("PRAGMA table_info(points)").fetchall()==fresh.execute("PRAGMA table_info(points)").fetchall()
pc,pt=re.search(r'val points=Table\("points","([^"]+)"\.split\(" "\),"([^"]+)"\)',(base/"LocalBackup.kt").read_text()).groups()
assert pc.split()==[r[1] for r in fresh.execute("PRAGMA table_info(points)")] and len(pt)==11
a=sqlite3.connect(":memory:")
archive=statements("BmsArchiveStore.kt")
for sql in archive:
    if sql.startswith("CREATE"): a.execute(sql)
t=sqlite3.connect(":memory:")
original=next(x for x in archive if x.startswith("CREATE TABLE telemetry"))
t.execute(original.replace(",cum_in REAL,cum_out REAL,ah_change REAL,integrated_ah REAL",""))
row=("pack",123,77.0,1.0,77,80,100.0,5,20,21,"3880,3885","","GPS")
row=row[:-1]+(12.0,"GPS")
t.execute("INSERT INTO telemetry VALUES ("+",".join("?"*14)+")",row)
for sql in archive:
    if sql.startswith("ALTER TABLE telemetry"): t.execute(sql)
assert t.execute("SELECT * FROM telemetry").fetchone()==row+(None,)*4
assert t.execute("PRAGMA table_info(telemetry)").fetchall()==a.execute("PRAGMA table_info(telemetry)").fetchall()
cols,types=re.search(r'val telemetry=Table\("telemetry","([^"]+)"\.split\(" "\),"([^"]+)"\)',(base/"LocalBackup.kt").read_text()).groups()
assert cols.split()==[r[1] for r in a.execute("PRAGMA table_info(telemetry)")]
assert len(types)==len(cols.split())
print("PASS SQLite v1/v2/v3/v4 -> v5 ride/curve preservation and telemetry backup schema")
