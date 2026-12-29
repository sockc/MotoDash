package com.sockc.motodash;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class NiuPreflight43Test {
    private RootOps.Result check(String stopped,String ps,String hits,String name,String uid) throws Exception {
        return check(stopped,ps,hits,name,uid,RootOps.verifiedStoppedCommand(10628));
    }
    private RootOps.Result check(String stopped,String ps,String hits,String name,String uid,String command) throws Exception {
        Path dir=Files.createTempDirectory("niu-preflight43");
        try {
            for (String[] tool:new String[][]{
                {"dumpsys","printf '    User 0: stopped=%s\\n' \"$FLAG\""},
                {"ps","printf 'PID NAME\\n%s\\n' \"$ROWS\""},
                {"pidof","if [ -z \"$HITS\" ]; then exit 1; fi; printf '%s\\n' \"$HITS\""},
                {"cat","case \"$1\" in */cmdline) [ -n \"$PROC_NAME\" ] && printf '%s\\000' \"$PROC_NAME\";; */status) [ -n \"$PROC_UID\" ] && printf 'Uid: %s %s %s %s\\n' \"$PROC_UID\" \"$PROC_UID\" \"$PROC_UID\" \"$PROC_UID\";; *) exit 1;; esac"}
            }) {
                File f=dir.resolve(tool[0]).toFile();
                Files.write(f.toPath(),("#!/bin/sh\n"+tool[1]+"\n").getBytes(StandardCharsets.UTF_8)); assertTrue(f.setExecutable(true));
            }
            ProcessBuilder pb=new ProcessBuilder("sh","-c",command).redirectErrorStream(true);
            Map<String,String> env=pb.environment();
            env.put("PATH",dir+":"+env.get("PATH")); env.put("FLAG",stopped); env.put("ROWS",ps);
            env.put("HITS",hits); env.put("PROC_NAME",name); env.put("PROC_UID",uid);
            Process p=pb.start(); ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=p.getInputStream()){byte[] b=new byte[1024];int n;while((n=in.read(b))!=-1)bytes.write(b,0,n);}
            return new RootOps.Result("fixture",p.waitFor(),bytes.toString("UTF-8"),"");
        } finally {
            File[] list=dir.toFile().listFiles(); if(list!=null)for(File f:list)f.delete(); dir.toFile().delete();
        }
    }
    @Test public void unrelatedPidofIsNotOfficial() throws Exception {
        RootOps.Result r=check("true","42 sh","42","sh","0");
        assertEquals(0,r.code);assertTrue(RootOps.parseVerifiedStopped(r).verified);assertTrue(r.output.contains("excluded=1"));
    }
    @Test public void stoppedAndNoPidIsVerified() throws Exception {
        assertTrue(RootOps.parseVerifiedStopped(check("true","","","","")).verified);
    }
    @Test public void trueOfficialMainAndChildBlock() throws Exception {
        for(String name:new String[]{"com.niu.cloud","com.niu.cloud:pushcore"}){
            assertEquals(43,check("true","42 "+name,"42",name,"10628").code);
        }
    }
    @Test public void externalKillMayLeavePackageNotStopped() throws Exception {
        RootOps.Result noPid=check("false","","","","");
        assertEquals(43,noPid.code);
        assertTrue(RootOps.launchable(RootOps.parseVerifiedStopped(noPid)));
        assertFalse(RootOps.parseVerifiedStopped(noPid).verified);
        String guard=RootOps.verifiedLaunchableCommand(10628);
        assertEquals(0,check("false","","","","",guard).code);
        assertEquals(0,check("true","","","","",guard).code);
        assertEquals(43,check("false","42 com.niu.cloud","42","com.niu.cloud","10628",guard).code);
        assertEquals(43,check("true","42 com.niu.cloud:pushcore","42","com.niu.cloud:pushcore","10628",guard).code);
        assertEquals(44,check("false","42 com.niu.cloud","42","","",guard).code);
        assertEquals(41,check("unknown","","","","",guard).code);
        assertFalse(RootOps.launchable(RootOps.parseVerifiedStopped(new RootOps.Result("fixture",43,"processes=0\n",""))));
        assertFalse(RootOps.launchable(RootOps.parseVerifiedStopped(new RootOps.Result("fixture",43,"stopped=false\nprocesses=0\nprocesses=1\n",""))));
    }
    @Test public void conflictingNameOrUidFailsClosed() throws Exception {
        assertEquals(45,check("true","42 com.niu.cloud","42","sh","0").code);
        assertEquals(45,check("true","42 sh","42","sh","10628").code);
        assertEquals(45,check("true","42 com.niu.cloud","42","com.niu.cloud","10000").code);
    }
    @Test public void disappearingPidIsRetryableNotVerified() throws Exception {
        RootOps.Result r=check("true","42 sh","42","",""); assertEquals(44,r.code);
        assertTrue(RootOps.parseVerifiedStopped(r).retryable);assertFalse(RootOps.parseVerifiedStopped(r).verified);
    }
}
