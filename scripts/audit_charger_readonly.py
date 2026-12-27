#!/usr/bin/env python3
"""Offline-only audit of captured MLC BLE envelopes. Outputs aggregate evidence,
never identifiers, raw payloads, keys or commands. No Bluetooth/network code."""
import argparse
import collections
import json
import re
from pathlib import Path

MAX_BYTES = 8 * 1024 * 1024
MAX_FRAMES = 20000
PATTERN = re.compile(r"MotoDashBleCapture ts=(\d+) session=(\d+) elapsed=(\d+) pid=(\d+) seq=(\d+) (TX|RX)(?: type=\d+)? len=(\d+) data=([0-9A-Fa-f ]+)\s*$")

def crc16(data):
    crc = 0xffff
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ (0x8005 if crc & 0x8000 else 0)) & 0xffff
    return crc

def crc_ok(data):
    return len(data) >= 8 and crc16(data[:-2]) == int.from_bytes(data[-2:], "big")

def records(paths):
    rows, conflicts = {}, set()
    duplicates = malformed = 0
    for path in paths:
        if path.stat().st_size > MAX_BYTES:
            raise ValueError("capture exceeds size limit")
        for line in path.read_text(errors="replace").splitlines():
            if "MotoDashBleCapture ts=" not in line or " seq=" not in line:
                continue
            m = PATTERN.search(line) if len(line) <= 4096 else None
            if not m:
                malformed += 1
                continue
            wall, session, elapsed, pid, seq, direction, size, data = m.groups()
            wall, session, elapsed, pid, seq, size = map(int,(wall,session,elapsed,pid,seq,size))
            parts = data.strip().split(" ")
            if not (0 < session <= wall <= session+600000 and pid>0 and seq>0 and 1<=size<=512 and len(parts)==size and all(len(x)==2 for x in parts)):
                malformed += 1
                continue
            key = (session,pid,seq)
            row = (wall,elapsed,direction,bytes.fromhex(data))
            if key in conflicts:
                continue
            if key in rows:
                if rows[key] == row:
                    duplicates += 1
                else:
                    conflicts.add(key)
                    del rows[key]
                continue
            if len(rows)+len(conflicts) >= MAX_FRAMES:
                raise ValueError("capture exceeds frame limit")
            rows[key] = row
    return rows, duplicates, len(conflicts), malformed

def envelopes(items):
    """Strict single active ordered envelope; header and end require peer ACK.
    Gaps, conflicts, unexpected direction, invalid lengths or padding break continuity."""
    current = None
    last = elapsed = None
    segment = 0
    for seq, row in items:
        _, now, direction, b = row
        if last is not None and (seq != last+1 or now < elapsed):
            current = None
            segment += 1
        last, elapsed = seq, now
        if current and current["stage"] in ("header_ack","end_ack"):
            if direction != current["dir"] and b == b"\x06":
                if current["stage"] == "end_ack":
                    current["end"] = now
                    yield current
                    current = None
                else:
                    current["stage"] = "fragments"
                continue
            current = None
            segment += 1
        if len(b)!=20 or b[0]!=0x55 or not 1<=b[3]<=16 or any(b[4+b[3]:]):
            current = None
            segment += 1
            continue
        typ, part, length = b[1:4]
        if part==0 and length==2:
            n=int.from_bytes(b[4:6],"little")
            if current:
                segment += 1
            current = dict(dir=direction,typ=typ,size=n,data=bytearray(),next=1,
                           start=now,segment=segment,stage="header_ack") if 1<=n<=4064 else None
            continue
        if not current or direction!=current["dir"] or typ!=current["typ"] or current["stage"]!="fragments":
            current = None
            segment += 1
            continue
        if part==255 and length==1 and b[4]==4 and len(current["data"])==current["size"]:
            current["stage"]="end_ack"
        elif part==current["next"] and length==min(16,current["size"]-len(current["data"])):
            current["data"].extend(b[4:4+length])
            current["next"]+=1
        else:
            current=None
            segment+=1

def audit(paths):
    rows, duplicates, conflicts, malformed = records(paths)
    groups=collections.defaultdict(list)
    for (session,pid,seq),row in sorted(rows.items()):
        groups[(session,pid)].append((seq,row))
    classes=collections.Counter()
    results=[]
    all_delays=[]
    signatures=set()
    for items in groups.values():
        pending=None
        requests=responses=pairs=post_handshake_pairs=0
        delays=[]
        first=last=None
        # The observed handshake shape is only a prerequisite for classifying
        # requests as post-initialization; it is not proof of authentication.
        handshake_stage=0
        handshake_count=0
        handshake_segment=None
        for e in envelopes(items):
            data=bytes(e["data"])
            valid=crc_ok(data)
            classes[(e["dir"],e["typ"],e["size"],valid if e["typ"]==3 else None)]+=1
            shape=(e["dir"],e["typ"],e["size"])
            if handshake_segment!=e["segment"]:
                handshake_segment=e["segment"]
                handshake_stage=0
            if shape==("RX",1,136):
                handshake_stage=1
            elif shape==("TX",2,100) and handshake_stage==1:
                handshake_stage=2
            elif shape==("RX",5,1) and handshake_stage==2:
                handshake_stage=3
                handshake_count+=1
            elif handshake_stage!=3:
                handshake_stage=0
            is_req=shape==("TX",3,9) and valid and data[:6]==b"\x11\x55\x52\x0a\x00\x01"
            is_status=shape==("RX",3,34) and valid and data[:6]==b"\x11\x55\x42\x0a\x00\x1a" and 1<=data[26]<=16 and data[27]<=data[26]
            if is_req:
                requests+=1
                signatures.add(data)
                pending=e
            elif is_status:
                responses+=1
                if pending and pending["segment"]==e["segment"] and 0<=e["end"]-pending["end"]<=3000:
                    delay=e["end"]-pending["end"]
                    delays.append(delay)
                    pairs+=1
                    if handshake_stage==3:
                        post_handshake_pairs+=1
                    ah=int.from_bytes(data[20:22],"little")/100
                    first=ah if first is None else first
                    last=ah
                pending=None
            else:
                pending=None
        all_delays.extend(delays)
        results.append(dict(frames=len(items),observed_handshakes=handshake_count,status_requests=requests,
                            valid_status_responses=responses,paired_status=pairs,continuous_after_handshake=post_handshake_pairs,first_counter_ah=first,last_counter_ah=last))
    return dict(unique_frames=len(rows),duplicate_records=duplicates,conflicts=conflicts,malformed=malformed,
                sessions=results,distinct_status_requests=len(signatures),paired_status=sum(s["paired_status"] for s in results),
                response_delay_ms=[min(all_delays),max(all_delays)] if all_delays else None,
                envelope_classes=[dict(direction=d,kind=t,length=n,crc_ok=v,count=c) for (d,t,n,v),c in sorted(classes.items())],
                independent_authentication="not_verified",device_history="not_verified")

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captures",nargs="+",type=Path)
    args=parser.parse_args()
    print(json.dumps(audit(args.captures),indent=2,ensure_ascii=False))
