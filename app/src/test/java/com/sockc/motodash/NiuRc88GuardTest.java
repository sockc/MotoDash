package com.sockc.motodash;

import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.Map;

/** Execute the actual shell guard with controlled power/foreground transitions. */
public class NiuRc88GuardTest {
    private static final RootOps.Task ORIGINAL=new RootOps.Task("com.termux/.Main",123);
    private static final String ENTRY="com.niu.cloud/com.niu.cloud.launch.WelComeActivity";
    private static final String CATEGORY="android.intent.category.LAUNCHER";
    private static void script(Path dir,String name,String body)throws Exception{
        Path f=dir.resolve(name);Files.write(f,("#!/bin/sh\n"+body+"\n").getBytes(StandardCharsets.UTF_8));
        assertTrue(f.toFile().setExecutable(true));
    }
    private RootOps.Result fixture(Path d,RootOps.Task previous,boolean dark,Map<String,String> env)throws Exception{
        Path log=d.resolve("am.log"),count=d.resolve("power.count"),frontCount=d.resolve("front.count");
        Files.deleteIfExists(log);Files.deleteIfExists(count);Files.deleteIfExists(frontCount);
        String cmd=RootOps.launchWithGuard(RootOps.timedLauncherCommand(ENTRY,CATEGORY,previous,dark),"true");
        if("1".equals(env.get("LARGE_DUMPS")))cmd=cmd.replace("printf ", "/usr/bin/printf ");
        ProcessBuilder b=new ProcessBuilder("sh","-c",cmd).redirectErrorStream(true);
        b.environment().put("PATH",d+":"+System.getenv("PATH"));b.environment().put("LOG",log.toString());
        b.environment().put("COUNT",count.toString());b.environment().put("FRONT_COUNT",frontCount.toString());b.environment().putAll(env);
        Process p=b.start();assertTrue(p.waitFor(10,TimeUnit.SECONDS));
        RootOps.Result r=new RootOps.Result("fixture",p.exitValue(),new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8),"");
        if(r.code!=0){assertFalse(r.output,Files.exists(log));assertTrue(r.output,r.preLaunchRejected());}
        else {assertTrue(r.output,r.coldLaunched());assertTrue(r.launchRequested());assertTrue(Files.exists(log));assertEquals("launched",new String(Files.readAllBytes(log),StandardCharsets.UTF_8).trim());}
        return r;
    }
    @Test public void screenTransitionsAndTaskChangesRejectWithoutLaunch()throws Exception{
        Path d=Files.createTempDirectory("niu88");
        try{
            script(d,"ps","printf 'PID NAME\\n'");
            script(d,"cat","case \"$1\" in /proc/uptime) echo '104.12 1.00';; */stat) pid=${1#/proc/}; pid=${pid%%/*}; printf '%s (sh) S' \"$pid\"; i=0; while [ $i -lt 18 ]; do printf ' 0'; i=$((i+1)); done; printf ' 10395 0\\n';; *) /bin/cat \"$@\";; esac");
            script(d,"am","echo launched > \"$LOG\"; printf 'Status: ok\\nLaunchState: COLD\\n'");
            script(d,"dumpsys","if [ \"${LARGE_DUMPS:-0}\" = 1 ]; then if [ \"$1\" = power ]; then n=4000; else n=1500; fi; awk -v n=\"$n\" 'BEGIN {for(i=0;i<n;i++) print \"  unrelated system diagnostic padding abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz\"}'; fi; if [ \"$1\" = power ]; then if [ -n \"${POWER_DUMP:-}\" ]; then printf '%s\\n' \"$POWER_DUMP\"; exit; fi; n=0; [ ! -f \"$COUNT\" ] || n=$(/bin/cat \"$COUNT\"); n=$((n+1)); echo \"$n\" > \"$COUNT\"; "+
                "wake=${WAKE:-Awake}; if [ \"$n\" -ge \"${TRANSITION_AT:-99}\" ]; then wake=${NEXT_WAKE:-Awake}; fi; "+
                "case \"$wake\" in UNKNOWN) echo unrelated;; CONFLICT) printf 'mWakefulness=Awake\\nmWakefulness=Asleep\\n';; ERROR) exit 1;; *) printf '  mWakefulness = %s  \\n' \"$wake\";; esac; exit; fi; "+
                "n=0; [ ! -f \"$FRONT_COUNT\" ] || n=$(/bin/cat \"$FRONT_COUNT\"); n=$((n+1)); echo \"$n\" > \"$FRONT_COUNT\"; "+
                "front=${FRONT:-ORIGINAL}; if [ \"$n\" -ge \"${TASK_CHANGE_AT:-99}\" ]; then front=OTHER; fi; echo 'Display #0 (activities from top to bottom):'; "+
                "case \"$front\" in ORIGINAL) echo ' topResumedActivity=ActivityRecord{abc u0 com.termux/.Main t123}';; "+
                "OTHER) echo ' topResumedActivity=ActivityRecord{abc u0 com.tencent.mm/.Main t456}';; "+
                "EMPTY) printf ' topResumedActivity=null\\n mFocusedApp=null\\n';; "+
                "FOCUS) printf ' topResumedActivity=ActivityRecord{a u0 com.android.systemui/.Keyguard t1}\\n mFocusedApp=ActivityRecord{b u0 com.termux/.Main t123}\\n';; "+
                "CONFLICT) printf ' topResumedActivity=ActivityRecord{a u0 com.termux/.Main t123}\\n mFocusedApp=ActivityRecord{b u0 com.niu.cloud/.Main t124}\\n';; esac; "+
                "echo 'Display #101 (activities from top to bottom):'; echo ' topResumedActivity=ActivityRecord{a u0 test.car/.Virtual t999}'");
            // Captured OnePlus OxygenOS 16 shape, including AA power group 25.
            String oneplus="  mWakefulness=Awake\n  mWakefulnessChanging=false\n  mHalInteractiveModeEnabled=true\n"+
                "Display Power: com.android.server.power.PowerManagerService$1@8fdfafb\nWakefulness Session Observer:\n"+
                "  Wakefulness Session Power Group powerGroupId: 0\n    current wakefulness: 1\n    mIsInteractive: true\n"+
                "  Wakefulness Session Power Group powerGroupId: 25\n    current wakefulness: 0\n    mIsInteractive: false";
            assertEquals(0,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus)).code);
            // Real handset: power 388189 bytes, activities 138562 bytes.
            // Large fixtures exceed both sizes; force external printf even on CI's
            // shell where printf is normally a builtin. All launch gates must pass.
            assertEquals(0,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus,"LARGE_DUMPS","1")).code);
            assertEquals(63,fixture(d,ORIGINAL,false,Map.of("WAKE","Asleep","LARGE_DUMPS","1")).code);
            assertEquals(64,fixture(d,ORIGINAL,false,Map.of("TASK_CHANGE_AT","2","LARGE_DUMPS","1")).code);
            assertEquals(68,fixture(d,ORIGINAL,false,Map.of("WAKE","ERROR","LARGE_DUMPS","1")).code);

            assertEquals(0,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus.replace("  mWakefulness=Awake\n",""))).code);
            assertEquals(0,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus+"\n    mWakefulness=Asleep")).code);
            RootOps.Result powerConflict=fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus.replace("mHalInteractiveModeEnabled=true","mHalInteractiveModeEnabled=false")));
            assertEquals(67,powerConflict.code);
            assertEquals("HAL_MODE_CONFLICT",RootOps.powerDiagnostic(powerConflict));
            assertEquals(67,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus.replace("mWakefulnessChanging=false","mWakefulnessChanging=true"))).code);
            assertEquals(67,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus.replace("current wakefulness: 1","current wakefulness: 0"))).code);
            assertEquals(67,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",oneplus.replace("  mWakefulness=Awake\n","").replace("powerGroupId: 0","powerGroupId: 23"))).code);
            String dark=oneplus.replace("mWakefulness=Awake","mWakefulness=Dozing").replace("mHalInteractiveModeEnabled=true","mHalInteractiveModeEnabled=false").replace("current wakefulness: 1","current wakefulness: 3").replace("mIsInteractive: true","mIsInteractive: false");
            assertEquals(0,fixture(d,ORIGINAL,true,Map.of("POWER_DUMP",dark)).code);
            assertEquals(63,fixture(d,ORIGINAL,false,Map.of("POWER_DUMP",dark)).code);
            assertEquals(0,fixture(d,ORIGINAL,false,Map.of()).code);
            assertEquals(0,fixture(d,ORIGINAL,true,Map.of("WAKE","Asleep","FRONT","FOCUS")).code);
            assertEquals(0,fixture(d,null,true,Map.of("WAKE","Dozing","FRONT","EMPTY")).code);
            RootOps.Result r=fixture(d,ORIGINAL,true,Map.of("WAKE","Asleep","TRANSITION_AT","3","NEXT_WAKE","Awake"));
            assertEquals(63,r.code);assertEquals("FINAL_PRESENTATION",r.guardPhase());
            r=fixture(d,ORIGINAL,false,Map.of("WAKE","Awake","TRANSITION_AT","2","NEXT_WAKE","Asleep"));
            assertEquals(63,r.code);assertEquals("PRESENTATION",r.guardPhase());
            r=fixture(d,ORIGINAL,false,Map.of("TASK_CHANGE_AT","2"));
            assertEquals(64,r.code);assertEquals("FINAL_PRESENTATION",r.guardPhase());
            assertEquals(67,fixture(d,ORIGINAL,true,Map.of("WAKE","UNKNOWN")).code);
            assertEquals(67,fixture(d,ORIGINAL,true,Map.of("WAKE","CONFLICT")).code);
            assertEquals(68,fixture(d,ORIGINAL,true,Map.of("WAKE","ERROR")).code);
            assertEquals(61,fixture(d,null,true,Map.of("WAKE","Asleep","FRONT","MISSING")).code);
            assertEquals(64,fixture(d,null,true,Map.of("WAKE","Asleep","FRONT","ORIGINAL")).code);
            assertEquals(61,fixture(d,ORIGINAL,false,Map.of("FRONT","CONFLICT")).code);
            assertNull(RootOps.timedLauncherCommand(ENTRY,CATEGORY,null,false));
        }finally{try(var f=Files.list(d)){for(Path p:f.collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(p);}Files.deleteIfExists(d);}
    }
    @Test public void blockedPresentationCannotAuthorizeMotionOrRapidRootLoop(){
        assertEquals(TimedInitPolicy.PRESENTATION_DARK,TimedInitPolicy.presentationMode(true,false));
        assertEquals(TimedInitPolicy.PRESENTATION_AWAKE,TimedInitPolicy.presentationMode(false,true));
        assertEquals(TimedInitPolicy.PRESENTATION_TRANSIENT,TimedInitPolicy.presentationMode(true,true));
        assertEquals(TimedInitPolicy.PRESENTATION_TRANSIENT,TimedInitPolicy.presentationMode(false,false));
        assertFalse(TimedInitPolicy.admit(true,true,false,true));
        assertTrue(TimedInitPolicy.admit(true,true,true,true));
        assertEquals(5000,TimedInitPolicy.preflightDelay(1,"GUARD_63_FINAL_PRESENTATION"));
        assertEquals(30000,TimedInitPolicy.preflightDelay(3,"POWER_MODE_CHANGED"));
        assertEquals(300000,TimedInitPolicy.preflightDelay(6,"GUARD_63_PRESENTATION"));
        assertEquals(300000,TimedInitPolicy.preflightDelay(20,"GUARD_67_PRESENTATION"));
    }
}

