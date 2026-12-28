package com.sockc.motodash;

/** Same speed field and checksum as MotoDash v0.15.6. No raw bytes retained. */
final class ProbeStats {
    long rx, valid, other, invalid, zero, qualifiedOther, first=-1, last=-1, firstSpeed=-1, lastSpeed=-1, largestGap;
    int max=-1, lastQualifiedField=-1;
    private final int[] fields={0x38,0x3a,0x68};
    private final long[] counts=new long[3];
    private final int[] min={256,256,256}, high={-1,-1,-1};
    private void candidate(byte[] b){
        if(b==null || (b.length!=11&&b.length!=12&&b.length!=14))return;
        int n=b.length;
        if(u(b,0)!=0x5a||u(b,1)!=0xa5||u(b,2)!=0||u(b,3)!=n-4||u(b,4)!=2||u(b,5)!=0x43||u(b,6)!=0x33||u(b,n-1)!=0x96)return;
        int sum=0;for(int i=0;i<n-2;i++)sum+=u(b,i);if((sum&255)!=u(b,n-2))return;
        for(int i=0;i<fields.length;i++){
            if(u(b,7)!=fields[i])continue;
            int value;
            if(i==0&&n==12)value=u(b,9);
            else if(i==1&&n==11)value=u(b,8);
            else if(i==2&&n==14&&u(b,8)==0x33&&u(b,10)==0x33&&u(b,11)==0x39)value=u(b,9);
            else continue;
            lastQualifiedField=fields[i];qualifiedOther++;counts[i]++;min[i]=Math.min(min[i],value);high[i]=Math.max(high[i],value);
        }
    }
    String fieldReport(){
        StringBuilder s=new StringBuilder();
        for(int i=0;i<fields.length;i++){
            if(i>0)s.append(' ');
            s.append(Integer.toHexString(fields[i])).append(":n=").append(counts[i]);
            if(counts[i]>0)s.append(",min=").append(min[i]).append(",max=").append(high[i]);
        }
        return s.toString();
    }
    void receive(byte[] b,long t) {
        lastQualifiedField=-1;candidate(b);rx++; if(first<0) first=t; last=t;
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
        +" qualifiedOther="+qualifiedOther+" maxCandidate="+(max<0?"—":max)+" firstRxMs="+first+" lastRxMs="+last+" firstSpeedMs="+firstSpeed
        +" lastSpeedMs="+lastSpeed+" largestSpeedGapMs="+largestGap;}
}

