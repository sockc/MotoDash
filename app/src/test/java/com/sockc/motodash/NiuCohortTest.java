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
    @Test public void readOnlyCohortHasNoCommandEffect()throws Exception{
        for(String mode:new String[]{"ok","changed","wronguid","missing"})
            fixture(capture(),"123 124",ROWS,mode,FRONT,false);
    }
    @Test public void noStopExecutorsExposed(){
        for(java.lang.reflect.Method method:RootOps.class.getDeclaredMethods())
            assertFalse(method.getName(),method.getName().startsWith("stop"));
    }
}
