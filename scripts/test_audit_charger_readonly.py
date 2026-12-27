"""Synthetic fixture tests, no real device credentials or captures."""
import tempfile
import unittest
from pathlib import Path
from audit_charger_readonly import audit, crc16

def packet(prefix, size):
    body=bytes.fromhex(prefix)+bytes(size-2-len(bytes.fromhex(prefix)))
    if size==34:
        body=bytearray(body); body[26]=4;body[27]=2;body=bytes(body)
    return body+crc16(body).to_bytes(2,"big")

def envelope(direction,kind,data):
    other="RX" if direction=="TX" else "TX"
    def frame(part,payload):
        return bytes([85,kind,part,len(payload)])+payload+bytes(16-len(payload))
    yield direction,frame(0,len(data).to_bytes(2,"little"))
    yield other,b"\x06"
    for i in range(0,len(data),16):
        yield direction,frame(i//16+1,data[i:i+16])
    yield direction,frame(255,b"\x04")
    yield other,b"\x06"

def fixture(with_handshake=True):
    frames=[]
    if with_handshake:
        for d,t,n in [("RX",1,136),("TX",2,100),("RX",5,1)]:
            frames.extend(envelope(d,t,bytes(n)))
    frames.extend(envelope("TX",3,packet("1155520a0001",9)))
    frames.extend(envelope("RX",3,packet("1155420a001a",34)))
    return frames

def report(frames,drop=None,dup=False,corrupt=None):
    lines=[]
    for i,(d,b) in enumerate(frames,1):
        if i==drop: continue
        if i==corrupt: b=b[:-1]+bytes([b[-1]^1])
        line=f"MotoDashBleCapture ts={100000+i*10} session=100000 elapsed={i*10} pid=123 seq={i} {d} len={len(b)} data={b.hex(' ')}"
        lines.append(line)
        if dup: lines.append(line)
    with tempfile.TemporaryDirectory() as tmp:
        f=Path(tmp)/"synthetic.txt";f.write_text("\n".join(lines))
        return audit([f])

class AuditTest(unittest.TestCase):
    def test_complete(self):
        r=report(fixture(),dup=True)
        self.assertEqual(r["paired_status"],1)
        self.assertEqual(r["sessions"][0]["continuous_after_handshake"],1)
        self.assertEqual(r["duplicate_records"],r["unique_frames"])
        self.assertEqual(r["independent_authentication"],"not_verified")
        self.assertEqual(r["device_history"],"not_verified")
    def test_no_handshake_not_authentication(self):
        r=report(fixture(False))
        self.assertEqual(r["paired_status"],1)
        self.assertEqual(r["sessions"][0]["continuous_after_handshake"],0)
    def test_invalid_crc(self):
        frames=list(envelope("TX",3,packet("1155520a0001",9)))
        bad=bytearray(packet("1155420a001a",34));bad[10]^=1
        frames.extend(envelope("RX",3,bad))
        r=report(frames)
        self.assertEqual(r["paired_status"],0)
        self.assertEqual(r["sessions"][0]["valid_status_responses"],0)
    def test_gap_and_bad_padding(self):
        f=fixture(False)
        self.assertEqual(report(f,drop=3)["paired_status"],0)
        self.assertEqual(report(f,corrupt=3)["paired_status"],0)

if __name__=="__main__":
    unittest.main()
