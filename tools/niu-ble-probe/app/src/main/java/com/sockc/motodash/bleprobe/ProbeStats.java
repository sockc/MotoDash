package com.sockc.motodash.bleprobe;

/** Same speed field and checksum as MotoDash v0.15.6. No raw bytes retained. */
final class ProbeStats {
    long rx, valid, other, invalid, zero, first=-1, last=-1, firstSpeed=-1, lastSpeed=-1, largestGap;
    int max=-1;
    void receive(byte[] b,long t) {
        rx++; if(first<0) first=t; last=t;
        if(b==null || b.length<8 || u(b,4)!=2||u(b,5)!=0x43||u(b,6)!=0x33||u(b,7)!=0x35){other++;return;}
        if(b.length!=11||u(b,0)!=0x5a||u(b,1)!=0xa5||u(b,2)!=0||u(b,3)!=7||u(b,10)!=0x96){invalid++;return;}
        int sum=0; for(int i=0;i<9;i++)sum+=u(b,i);
        int v=u(b,8)-0x33;
        if((sum&255)!=u(b,9)||v<0||v>160){invalid++;return;}
        valid++; if(v==0)zero++; max=Math.max(max,v);
        if(firstSpeed<0)firstSpeed=t;
        if(lastSpeed>=0)largestGap=Math.max(largestGap,t-lastSpeed);
        lastSpeed=t;
    }
    private static int u(byte[] b,int i){return b[i]&255;}
    String report(){return "rx="+rx+" valid="+valid+" other="+other+" invalid="+invalid+" zero="+zero
        +" maxCandidate="+(max<0?"—":max)+" firstRxMs="+first+" lastRxMs="+last+" firstSpeedMs="+firstSpeed
        +" lastSpeedMs="+lastSpeed+" largestSpeedGapMs="+largestGap;}
}
