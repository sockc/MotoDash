package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class NiuSmartFieldEvidenceTest {
    @Test public void stableAndExperimentalFieldLogs(){
        SmartPolicy a=new SmartPolicy(false);a.arm(21134);
        assertEquals(SmartPolicy.StopReason.NONE,a.onEvidence(24213,true,false));
        assertEquals(SmartPolicy.StopReason.NONE,a.onEvidence(27000,true,false));
        assertEquals(SmartPolicy.StopReason.NONE,a.onEvidence(27300,true,false));
        assertEquals(SmartPolicy.StopReason.SPEED,a.onEvidence(27706,true,false));
        SmartPolicy b=new SmartPolicy(true);b.arm(21030);
        for(int i=0;i<4;i++)assertEquals(SmartPolicy.StopReason.NONE,b.onEvidence(30000+i*500,false,true));
        assertEquals(SmartPolicy.StopReason.NONE,b.onEvidence(207166,true,false));
        assertEquals(SmartPolicy.StopReason.NONE,b.onEvidence(207750,true,false));
        assertEquals(SmartPolicy.StopReason.SPEED,b.onEvidence(208264,true,false));
        assertFalse(b.expire(321030));
    }
    private static byte[] qualified(){byte[] b={(byte)0x5a,(byte)0xa5,0,7,2,0x43,0x33,0x3a,0x33,0,(byte)0x96};int sum=0;for(int i=0;i<9;i++)sum+=b[i]&255;b[9]=(byte)sum;return b;}
    @Test public void unknownOrCorruptNeverCounts(){
        ProbeStats stats=new ProbeStats();byte[] valid=qualified();stats.receive(valid,1);assertEquals(1,stats.qualifiedOther);
        valid[9]++;stats.receive(valid,2);assertEquals(1,stats.qualifiedOther);
        valid=qualified();valid[7]=0x42;int sum=0;for(int i=0;i<9;i++)sum+=valid[i]&255;valid[9]=(byte)sum;
        stats.receive(valid,3);assertEquals(1,stats.qualifiedOther);assertEquals(0,stats.valid);
    }
}
