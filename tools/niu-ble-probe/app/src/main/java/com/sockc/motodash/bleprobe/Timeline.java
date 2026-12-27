package com.sockc.motodash.bleprobe;

/** 5-second bins, bounded; aggregates only allowlisted telemetry. */
final class Timeline {
    static final int BIN_MS=5000, LIMIT=64;
    private final ProbeStats[] bins=new ProbeStats[LIMIT];
    void receive(byte[] b,long t){
        if(t<0||t>=BIN_MS*(long)LIMIT)return;
        int i=(int)(t/BIN_MS);
        if(bins[i]==null)bins[i]=new ProbeStats();
        bins[i].receive(b,t-i*(long)BIN_MS);
    }
    String report(long cycleStartMs,long elapsedMs){
        StringBuilder s=new StringBuilder();
        int n=(int)Math.min(LIMIT,(Math.max(0,elapsedMs)+BIN_MS-1)/BIN_MS);
        for(int i=0;i<n;i++){
            ProbeStats p=bins[i];
            long from=i*(long)BIN_MS;
            s.append("bin startMs=").append(cycleStartMs+from).append(" durationMs=").append(Math.min(BIN_MS,elapsedMs-from));
            if(p==null)s.append(" rx=0 speedN=0");
            else s.append(" rx=").append(p.rx).append(" speedN=").append(p.valid).append(" speedMax=").append(p.max<0?"—":p.max).append(" fields=").append(p.fieldReport());
            s.append('\n');
        }
        return s.toString();
    }
}
