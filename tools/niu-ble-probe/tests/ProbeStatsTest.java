package com.sockc.motodash.bleprobe;
public final class ProbeStatsTest {
    private static byte[] frame(int speed){
        byte[] b={(byte)0x5a,(byte)0xa5,0,7,2,0x43,0x33,0x35,(byte)(0x33+speed),0,(byte)0x96};
        int s=0;for(int i=0;i<9;i++)s+=b[i]&255;b[9]=(byte)s;return b;
    }
    private static byte[] checked(int... a){
        byte[] b=new byte[a.length];for(int i=0;i<a.length;i++)b[i]=(byte)a[i];
        int sum=0;for(int i=0;i<b.length-2;i++)sum+=b[i]&255;b[b.length-2]=(byte)sum;return b;
    }
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        ProbeStats p=new ProbeStats();
        p.receive(frame(0),100);p.receive(frame(25),400);p.receive(frame(28),1200);
        byte[] bad=frame(5);bad[9]^=1;p.receive(bad,1300);
        p.receive(new byte[25],1400);p.receive(frame(161),1450);
        check(p.rx==6&&p.valid==3&&p.invalid==2&&p.other==1);
        check(p.zero==1&&p.max==28&&p.firstSpeed==100&&p.lastSpeed==1200&&p.largestGap==800);
        ProbeStats q=new ProbeStats();
        q.receive(checked(0x5a,0xa5,0,8,2,0x43,0x33,0x38,0x33,0x55,0,0x96),1);
        q.receive(checked(0x5a,0xa5,0,7,2,0x43,0x33,0x3a,0x51,0,0x96),2);
        q.receive(checked(0x5a,0xa5,0,10,2,0x43,0x33,0x68,0x33,0x36,0x33,0x39,0,0x96),3);
        byte[] fail=checked(0x5a,0xa5,0,7,2,0x43,0x33,0x3a,0x52,0,0x96);fail[9]^=1;q.receive(fail,4);
        check(q.valid==0&&q.other==4);
        check(q.fieldReport().equals("38:n=1,min=85,max=85 3a:n=1,min=81,max=81 68:n=1,min=54,max=54"));
        check(SessionPlan.pauseAfter(1)==10000&&SessionPlan.pauseAfter(2)==60000);
        boolean rejected=false;try{SessionPlan.pauseAfter(3);}catch(IllegalArgumentException e){rejected=true;}check(rejected);
        System.out.println("PASS: speed, checksum, allowlisted unverified field aggregates and reconnect schedule");
    }
}
