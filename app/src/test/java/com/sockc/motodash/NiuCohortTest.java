package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual generated shell against fake Android commands, not a kill on the host. */
public class NiuCohortTest {
    private static void script(Path d,String name,String body)throws Exception{
        Path f=d.resolve(name);Files.write(f,("#!/bin/sh\n"+body+"\n").getBytes(StandardCharsets.UTF_8));assertTrue(f.toFile().setExecutable(true));
    }
    private RootOps.Result fixture(String cmd,String hits,String rows,String mode,String front,boolean stopped)throws Exception{
        return fixture(cmd,hits,rows,mode,front,stopped,"Awake");
    }
    private RootOps.Result fixture(String cmd,String hits,String rows,String mode,String front,boolean stopped,String wake)throws Exception{
        Path d=Files.createTempDirectory("niu-cohort");
        try{
            script(d,"pidof","[ -n \"$HITS\" ] || exit 1; printf '%s\\n' \"$HITS\"");
            script(d,"ps","printf 'PID NAME\\n%s\\n' \"$ROWS\"");
            script(d,"cat","pid=${1#/proc/}; pid=${pid%%/*}; case \"$1\" in */cmdline) case \"$pid:$MODE\" in 124:missing) exit 1;; 124:child) printf 'com.niu.cloud:pushcore\\000';; 124:wrongname|99:*) printf 'sh\\000';; *) printf 'com.niu.cloud\\000';; esac;; "+
                "*/status) uid=10628; case \"$pid:$MODE\" in 124:wronguid|124:wrongname|99:*) uid=0;; esac; printf 'Uid: %s %s %s %s\\n' \"$uid\" \"$uid\" \"$uid\" \"$uid\";; "+
                "*/stat) ticks=456; [ \"$pid\" = 124 ] && ticks=457; [ \"$MODE\" = changed ] && ticks=999; printf '%s (com.niu.cloud) S' \"$pid\"; i=0; while [ $i -lt 18 ]; do printf ' 0'; i=$((i+1)); done; printf ' %s 0\\n' \"$ticks\";; esac");
            script(d,"dumpsys","if [ \"$1\" = power ]; then echo \"mWakefulness=$WAKE\"; exit; fi; echo 'Display #0 (activities from top to bottom):'; "+
                "case \"$FRONT\" in MISSING) ;; EMPTY) printf ' topResumedActivity=null\\n mFocusedApp=null\\n';; "+
                "MALFORMED) printf ' topResumedActivity=ActivityRecord{broken}\\n mFocusedApp=null\\n';; "+
                "MULTI) printf ' topResumedActivity=ActivityRecord{a u0 com.termux/.MainActivity t123}\\n mResumedActivity=ActivityRecord{b u0 com.niu.cloud/.MainActivity t124}\\n';; "+
                "KEYGUARD_USER_NIU) printf ' topResumedActivity=ActivityRecord{a u0 com.android.systemui/.Keyguard t2}\\n mFocusedApp=ActivityRecord{b u0 com.niu.cloud/.MainActivity t124}\\n';; "+
                "FOCUS_CONFLICT) printf ' topResumedActivity=ActivityRecord{a u0 com.termux/.MainActivity t123}\\n mFocusedApp=ActivityRecord{b u0 com.niu.cloud/.MainActivity t124}\\n';; "+
                "FAILED) printf ' topResumedActivity=null\\n mFocusedApp=null\\n'; exit 1;; "+
                "*) printf ' topResumedActivity=ActivityRecord{abc u0 %s t123}\\n' \"$FRONT\";; esac");
            script(d,"am","echo \"$*\" > \"$LOG\"");
            ProcessBuilder pb=new ProcessBuilder("sh","-c",cmd).redirectErrorStream(true);
            Map<String,String> env=pb.environment();env.put("PATH",d+":"+env.get("PATH"));env.put("HITS",hits);env.put("ROWS",rows);env.put("MODE",mode);env.put("FRONT",front);env.put("WAKE",wake);env.put("LOG",d.resolve("am.log").toString());
            Process p=pb.start();assertTrue(p.waitFor(10,TimeUnit.SECONDS));String output=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
            assertEquals(stopped,Files.exists(d.resolve("am.log")));
            return new RootOps.Result("fixture",p.exitValue(),output,"");
        }finally{try(var files=Files.list(d)){for(Path file:files.collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(file);}Files.deleteIfExists(d);}
    }
    private String capture(){return RootOps.timedCohortCommand(10628)+"printf 'cohort=%s\\nmains=%s children=%s excluded=%s candidates=%s\\n' \"$cohort\" \"$mains\" \"$children\" \"$excluded\" \"$candidates\"";}
    private static final String ROWS="123 com.niu.cloud\n124 com.niu.cloud", FRONT="com.termux/.MainActivity";
    @Test public void twoRealMainsCanonicalAndUnrelatedExcluded()throws Exception{
        RootOps.IdentityCheck proof=RootOps.parseTimedCohort(fixture(capture(),"124 99 123 123",ROWS,"ok",FRONT,false));
        assertEquals("123:456,124:457",proof.token);assertTrue(proof.reason.contains("excluded=1"));assertTrue(proof.reason.contains("main=2"));
        assertTrue(RootOps.cohortBornDuring(proof.token,4550,4600,100));
        assertEquals(4570L,RootOps.cohortBirthElapsedMs(proof.token,100,4550,4600));
        assertFalse(RootOps.cohortBornDuring("123:356,124:457",4550,4600,100));
    }
    @Test public void childAndDuplicateAreNotMultipleMain()throws Exception{
        RootOps.IdentityCheck proof=RootOps.parseTimedCohort(fixture(capture(),"124 123 123","123 com.niu.cloud\n124 com.niu.cloud:pushcore","child",FRONT,false));
        assertEquals("123:456",proof.token);assertTrue(proof.reason.contains("children=1"));
    }
    @Test public void missingOrConflictCannotAuthorizeStop()throws Exception{
        RootOps.IdentityCheck transientFailure=RootOps.parseTimedCohort(fixture(capture(),"123 124",ROWS,"missing",FRONT,false));
        assertNull(transientFailure.token);assertTrue(transientFailure.retryable);
        assertEquals(77,fixture(capture(),"123 124",ROWS,"wronguid",FRONT,false).code);
        assertEquals(76,fixture(capture(),"123 124",ROWS,"wrongname",FRONT,false).code);
    }
    @Test public void stopRequiresExactCohortAndNonOfficialForeground()throws Exception{
        String cmd=RootOps.stopTimedCohortCommand("123:456,124:457",10628,false);
        assertEquals(0,fixture(cmd,"123 124",ROWS,"ok",FRONT,true).code);
        assertEquals(57,fixture(cmd,"123","123 com.niu.cloud","ok",FRONT,false).code);
        assertEquals(57,fixture(cmd,"123 124",ROWS,"changed",FRONT,false).code);
        assertEquals(63,fixture(cmd,"123 124",ROWS,"ok","com.niu.cloud/.MainActivity",false).code);
        assertNull(RootOps.stopTimedCohortCommand("124:457,123:456",10628,false));
        assertNull(RootOps.stopTimedCohortCommand("123:456,123:457",10628,false));
    }
    @Test public void guardedDarkStopCannotReacquireUserForeground()throws Exception{
        String cohort="123:456,124:457", official="com.niu.cloud/.MainActivity";
        RootOps.Task owned=new RootOps.Task(official,123);
        String away=RootOps.stopTimedCohortGuardedCommand(cohort,10628,true,null);
        assertEquals(63,fixture(away,"123 124",ROWS,"ok",official,false,"Asleep").code);
        assertEquals(0,fixture(away,"123 124",ROWS,"ok",FRONT,true,"Asleep").code);
        String cold=RootOps.stopTimedCohortGuardedCommand(cohort,10628,true,owned);
        assertEquals(0,fixture(cold,"123 124",ROWS,"ok",official,true,"Asleep").code);
        assertEquals(63,fixture(cold,"123 124",ROWS,"ok",official,false,"Awake").code);
        assertEquals(63,fixture(cold,"123 124",ROWS,"ok","com.niu.cloud/.Different",false,"Asleep").code);
        assertEquals(57,fixture(cold,"123 124",ROWS,"changed",official,false,"Asleep").code);
        for(String bad:new String[]{"MISSING","MALFORMED","MULTI","KEYGUARD_USER_NIU","FOCUS_CONFLICT","FAILED"}){
            assertEquals(63,fixture(cold,"123 124",ROWS,"ok",bad,false,"Asleep").code);
            assertEquals(63,fixture(away,"123 124",ROWS,"ok",bad,false,"Asleep").code);
        }
        assertEquals(0,fixture(away,"123 124",ROWS,"ok","EMPTY",true,"Asleep").code);
        assertEquals(63,fixture(away,"123 124",ROWS,"ok","EMPTY",false,"Awake").code);
        assertEquals(57,fixture(away,"123 124",ROWS,"changed","EMPTY",false,"Asleep").code);
    }
}
