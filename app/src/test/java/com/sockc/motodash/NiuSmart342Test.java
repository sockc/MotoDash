package com.sockc.motodash;

import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public class NiuSmart342Test {
    @Test public void timerStartsAtVerifiedBirth() {
        assertEquals(10050L,RootOps.birthElapsedMs("123:1005",100,10000,10800));
        assertEquals(13050L,TimedInitPolicy.runDeadline(10050,3));
        assertEquals(10000L,RootOps.birthElapsedMs("123:999",100,10000,10800));
        assertEquals(10800L,RootOps.birthElapsedMs("123:1081",100,10000,10800));
        assertEquals(-1L,RootOps.birthElapsedMs("123:99999999999999999999",100,10000,10800));
        assertEquals(-1L,RootOps.birthElapsedMs("123:1005",0,10000,10800));
    }
    @Test public void boundedManualReviewWithContinuingAa() {
        assertEquals(60000L,TimedInitPolicy.manualDelay(1));
        assertEquals(120000L,TimedInitPolicy.manualDelay(2));
        assertEquals(480000L,TimedInitPolicy.manualDelay(4));
        assertEquals(900000L,TimedInitPolicy.manualDelay(20));
        assertTrue(TimedInitPolicy.manualReviewAllowed(5,false,true));
        assertFalse(TimedInitPolicy.manualReviewAllowed(6,false,true));
        assertTrue(TimedInitPolicy.manualReviewAllowed(20,true,true));
        assertFalse(TimedInitPolicy.manualReviewAllowed(20,true,false));
    }
    private static void script(Path dir,String name,String content)throws Exception{
        Path p=dir.resolve(name);Files.write(p,("#!/bin/sh\n"+content+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));assertTrue(p.toFile().setExecutable(true));
    }
    private static int shell(Path dir,String command,Map<String,String> vars)throws Exception{
        ProcessBuilder b=new ProcessBuilder("sh","-c",command).redirectErrorStream(true);
        b.environment().put("PATH",dir+":"+System.getenv("PATH"));b.environment().putAll(vars);
        Process p=b.start();assertTrue(p.waitFor(10,java.util.concurrent.TimeUnit.SECONDS));return p.exitValue();
    }
    @Test public void darkFocusedTaskFallbackNeverUsedWhileAwake()throws Exception{
        Path d=Files.createTempDirectory("niu342");
        try{
            script(d,"dumpsys","if [ \"$1\" = power ]; then echo \"mWakefulness=$WAKE\"; exit; fi\n"+
                "echo 'Display #0 (activities from top to bottom):'\n"+
                "echo ' mFocusedApp=ActivityRecord{a u0 com.niu.cloud/.main.MainActivityNew t21408}'\n"+
                "if [ \"$AMBIG\" = 1 ]; then echo ' mFocusedApp=ActivityRecord{b u0 com.other/.Main t8}'; fi\n"+
                "if [ \"$RESUMED\" = 1 ]; then echo ' topResumedActivity=ActivityRecord{c u0 com.other/.Main t8}'; fi\n"+
                "if [ \"$SYSUI\" = 1 ]; then echo ' topResumedActivity=ActivityRecord{z u0 com.android.systemui/.Keyguard t9}'; fi\n"+
                "echo ' Hist #0: ActivityRecord{d u0 com.termux/.app.TermuxActivity t21409}'\n"+
                "echo 'Display #103 (activities from top to bottom):'\n"+
                "echo ' mFocusedApp=ActivityRecord{e u0 com.google.android.projection.gearhead/.Virtual t100}'");
            script(d,"am","exit 0");
            RootOps.Task before=new RootOps.Task("com.termux/.app.TermuxActivity",21409);
            RootOps.Task owned=new RootOps.Task("com.niu.cloud/.main.MainActivityNew",21408);
            String cmd=RootOps.restoreLockedTimedCommand(before,owned);
            assertEquals(0,shell(d,cmd,Map.of("WAKE","Asleep")));
            assertEquals(63,shell(d,cmd,Map.of("WAKE","Awake")));
            assertEquals(0,shell(d,cmd,Map.of("WAKE","Asleep","SYSUI","1")));
            assertEquals(63,shell(d,cmd,Map.of("WAKE","Awake","SYSUI","1")));
            assertEquals(61,shell(d,cmd,Map.of("WAKE","Asleep","AMBIG","1")));
            assertEquals(64,shell(d,cmd,Map.of("WAKE","Asleep","RESUMED","1")));
            assertEquals(61,shell(d,RootOps.restoreTimedCommand(before,owned),Map.of("WAKE","Asleep")));
        }finally{
            try(var f=Files.list(d)){for(Path p:f.collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(p);}Files.deleteIfExists(d);
        }
    }
}
