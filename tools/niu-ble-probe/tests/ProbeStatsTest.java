package com.sockc.motodash.bleprobe;
public final class ProbeStatsTest {
    private static byte[] frame(int speed){
        byte[] b={(byte)0x5a,(byte)0xa5,0,7,2,0x43,0x33,0x35,(byte)(0x33+speed),0,(byte)0x96};
        int s=0;for(int i=0;i<9;i++)s+=b[i]&255;b[9]=(byte)s;return b;
    }
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        ProbeStats p=new ProbeStats();
        p.receive(frame(0),100);p.receive(frame(25),400);p.receive(frame(28),1200);
        byte[] bad=frame(5);bad[9]^=1;p.receive(bad,1300);
        p.receive(new byte[25],1400);p.receive(frame(161),1450);
        check(p.rx==6&&p.valid==3&&p.invalid==2&&p.other==1);
        check(p.zero==1&&p.max==28&&p.firstSpeed==100&&p.lastSpeed==1200&&p.largestGap==800);
        System.out.println("PASS: known speed field, checksum, unknown frames and timing");
    }
}
