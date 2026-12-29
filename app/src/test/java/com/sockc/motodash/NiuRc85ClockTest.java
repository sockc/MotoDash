package com.sockc.motodash;

import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class NiuRc85ClockTest {
    @Test public void kernelAndAndroidClockDomainsAreMeasuredNotAssumed(){
        assertEquals(0,RootOps.kernelStatOffset(10395,100,104000,103900,104800,23900,24800));
        long offset=RootOps.kernelStatOffset(2395,100,104000,103900,104800,23900,24800);
        assertEquals(80000L,offset);
        assertEquals(Long.MIN_VALUE,RootOps.kernelStatOffset(2395,100,104000,103900,104800,23900,24500));
        RootOps.BirthProof proof=RootOps.proveKernelBirth("123:2401,124:2402",104000,104700,105400,100,
            103900,104800,105000,105500,Collections.emptySet(),offset);
        assertTrue(proof.reason,proof.elapsedMs>=104020);
        assertFalse(proof.prewarmed);
        assertEquals(-1,RootOps.proveKernelBirth("123:2000",104000,104700,105400,100,
            103900,104800,105000,105500,Collections.emptySet(),offset).elapsedMs);
        assertEquals(-1,RootOps.proveKernelBirth("123:2401",104000,104700,160000,100,
            103900,104800,105000,105500,Collections.emptySet(),offset).elapsedMs);
    }
    @Test public void oldProcessRequiresExactPreLaunchUsapIdentity(){
        Set<String> pre=Set.of("123:2000");
        RootOps.BirthProof p=RootOps.proveKernelBirth("123:2000,124:2402",104000,104700,105400,100,
            103900,104800,105000,105500,pre,80000);
        assertTrue(p.reason,p.prewarmed);
        assertEquals(104800,p.elapsedMs); // never run a timer from an old zygote birth
        assertEquals(-1,RootOps.proveKernelBirth("123:1999,124:2402",104000,104700,105400,100,
            103900,104800,105000,105500,pre,80000).elapsedMs);
        assertEquals(-1,RootOps.proveKernelBirth("125:2000,124:2402",104000,104700,105400,100,
            103900,104800,105000,105500,pre,80000).elapsedMs);
        assertTrue(RootOps.prewarmTokens("md_prewarm=123:2000\nmd_prewarm=123:2000\n").isEmpty());
    }
    @Test public void rejectionOnlyRefundsExplicitNonLaunch(){
        assertTrue(new RootOps.Result("su",64,"md_guard_rejected=64\n","").preLaunchRejected());
        assertFalse(new RootOps.Result("su",64,"md_guard_rejected=63\n","").preLaunchRejected());
        assertFalse(new RootOps.Result("su",-3,"","timeout").preLaunchRejected());
        assertFalse(new RootOps.Result("su",64,"md_guard_rejected=64\nmd_launch_request=1\n","").preLaunchRejected());
        assertTrue(new RootOps.Result("su",1,"md_launch_request=1\n","").launchRequested());
        assertEquals(104120,RootOps.bootClockMs("md_boot_start=104.12\n","md_boot_start"));
        assertEquals(-1,RootOps.bootClockMs("md_boot_start=104.12\nmd_boot_start=104.13\n","md_boot_start"));
    }
    @Test public void boundedRetryAndContinuousAaAreSeparate(){
        assertEquals(1000,TimedInitPolicy.reviewDelay(1,false));
        assertEquals(1000,TimedInitPolicy.reviewDelay(3,false));
        assertEquals(15000,TimedInitPolicy.reviewDelay(4,false));
        assertEquals(5000,TimedInitPolicy.reviewDelay(1,true));
        TimedInitPolicy p=new TimedInitPolicy();p.attach(0);p.demand(true,0);
        p.launch(10000);p.launch(70000);p.launch(190000);
        assertTrue(p.canRenewAa(490000,false)); // no first valid frame yet
        p.frame(491000,true,false);p.launch(510000);p.launch(570000);p.launch(690000);
        assertFalse(p.canRenewAa(990000,false)); // previously verified, now parked
        assertTrue(p.canRenewAa(990000,true));
    }
    private static void script(Path d,String name,String body)throws Exception{
        Path f=d.resolve(name);Files.write(f,("#!/bin/sh\n"+body+"\n").getBytes(StandardCharsets.UTF_8));assertTrue(f.toFile().setExecutable(true));
    }
    @Test public void actualLaunchShellCannotEnterCommandAfterGuardFailure()throws Exception{
        Path d=Files.createTempDirectory("niu85-guard");
        try{
            script(d,"ps","printf 'PID NAME\\n'");
            script(d,"cat","case \"$1\" in /proc/uptime) echo '104.12 1.00';; */stat) pid=${1#/proc/}; pid=${pid%%/*}; printf '%s (sh) S' \"$pid\"; i=0; while [ $i -lt 18 ]; do printf ' 0'; i=$((i+1)); done; printf ' 10395 0\\n';; esac");
            script(d,"am","echo launched > \"$LOG\"; printf 'Status: ok\\nLaunchState: COLD\\n'");
            for(boolean pass:new boolean[]{false,true}){
                ProcessBuilder b=new ProcessBuilder("sh","-c",RootOps.timedLaunchWithClock("true; am start -W",pass?"true":"exit 43")).redirectErrorStream(true);
                b.environment().put("PATH",d+":"+System.getenv("PATH"));b.environment().put("LOG",d.resolve("am.log").toString());
                Process p=b.start();assertTrue(p.waitFor(10,TimeUnit.SECONDS));
                RootOps.Result result=new RootOps.Result("fixture",p.exitValue(),new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8),"");
                assertEquals(pass,Files.exists(d.resolve("am.log")));
                if(pass){assertTrue(result.coldLaunched());assertTrue(result.launchRequested());assertEquals(10395,RootOps.shellTicks(result.output));}
                else assertTrue(result.output,result.preLaunchRejected());
            }
        }finally{try(var files=Files.list(d)){for(Path file:files.collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(file);}Files.deleteIfExists(d);}
    }
}
