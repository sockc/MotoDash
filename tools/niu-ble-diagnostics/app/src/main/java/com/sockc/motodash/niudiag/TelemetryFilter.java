package com.sockc.motodash.niudiag;

/** Only stationary/riding telemetry patterns already observed. No arbitrary payload output. */
public final class TelemetryFilter {
    private TelemetryFilter() {}
    public static String lengthOnly(byte[] v){return "len="+(v==null?"?":v.length)+" payload=omitted";}
    public static String descriptor(byte[] v){
        if(v!=null&&v.length==2&&v[1]==0&&(v[0]==0||v[0]==1||v[0]==2))
            return "cccd_mode="+v[0];
        return lengthOnly(v);
    }
    public static String describe(byte[] v){
        if(v==null||v.length<10||v.length>14)return lengthOnly(v);
        int n=v.length;
        if((v[0]&255)!=0x5a||(v[1]&255)!=0xa5
            ||(((v[2]&255)<<8)|(v[3]&255))+4!=n||(v[n-1]&255)!=0x96)return lengthOnly(v);
        int sum=0;for(int i=0;i<n-2;i++)sum+=v[i]&255;
        if((sum&255)!=(v[n-2]&255))return lengthOnly(v);
        int group=((v[4]&255)<<8)|(v[5]&255),field=v[7]&255;
        if((v[6]&255)!=0x33)return lengthOnly(v);
        boolean single=n==11&&((group==0x0243&&(field==0x35||field==0x39||field==0x3a||field==0x40))||
                (group==0x0264&&(field==0x4f||field==0x51)));
        boolean pair=n==14&&group==0x0243&&field==0x68;
        if(!single&&!pair)return lengthOnly(v);
        // Only allowlisted typed numeric observations, not the original frame.
        String out="telemetry group="+Integer.toHexString(group)+" field="+Integer.toHexString(field)+" len="+n;
        if(single){
            int raw=v[8]&255;
            if(group==0x0243&&field==0x35){
                if(raw<0x33||raw>0x33+160)return lengthOnly(v);
                return out+" speed_candidate_kmh="+(raw-0x33);
            }
            return out+" raw_u8="+raw;
        }
        // 0x68 meaning unverified: report only numeric values that change in the observed pattern.
        if((v[8]&255)!=0x33||(v[10]&255)!=0x33||(v[11]&255)!=0x39)return lengthOnly(v);
        return out+" raw_field="+(v[9]&255);
    }
}
