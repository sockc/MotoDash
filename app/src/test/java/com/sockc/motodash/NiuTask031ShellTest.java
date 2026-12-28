package com.sockc.motodash;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

/** Executes the actual generated shell, with all Android commands substituted by fixtures. */
public class NiuTask031ShellTest {
    private static final RootOps.Task ORIGINAL=new RootOps.Task("com.termux/.app.TermuxActivity",21409);
    private static final RootOps.Task NIU=new RootOps.Task("com.niu.cloud/.main.MainActivityNew",21408);
    private static final String ID="123:456";
    private static void script(Path dir,String name,String text)throws Exception{
        Path file=dir.resolve(name);Files.write(file,("#!/bin/sh\n"+text+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(file.toFile().setExecutable(true));
    }
    private static int run(Path dir,String command,Map<String,String> env,String expected)throws Exception{
        Path log=dir.resolve("am.log");Files.deleteIfExists(log);
        ProcessBuilder p=new ProcessBuilder("sh","-c",command).redirectErrorStream(true);
        p.environment().put("PATH",dir+":"+System.getenv("PATH"));
        p.environment().put("MOCK_LOG",log.toString());
        p.environment().putAll(env);
        Process child=p.start();
        assertTrue(child.waitFor(10,java.util.concurrent.TimeUnit.SECONDS));
        String output=new String(child.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        String actual=Files.exists(log)?new String(Files.readAllBytes(log),java.nio.charset.StandardCharsets.UTF_8).trim():"";
        assertEquals(expected,actual);
        if(!expected.isEmpty())assertTrue(output.contains("Status: ok"));
        return child.exitValue();
    }
    @Test public void actualShellGuards()throws Exception{
        Path dir=Files.createTempDirectory("niu-task031");
        try{
            script(dir,"dumpsys",
                "if [ \"$1\" = power ]; then echo \"mWakefulness=${WAKE:-Awake}\"; exit; fi\n"+
                "echo 'Display #0 (activities from top to bottom):'\n"+
                "if [ \"${FRONT:-NIU}\" = NIU ]; then echo '  topResumedActivity=ActivityRecord{abc u0 com.niu.cloud/.main.MainActivityNew t21408}'; "+
                "elif [ \"$FRONT\" = TERMUX ]; then echo '  topResumedActivity=ActivityRecord{abc u0 com.termux/.app.TermuxActivity t21409}'; "+
                "elif [ \"$FRONT\" = OTHER ]; then echo '  topResumedActivity=ActivityRecord{abc u0 com.tencent.mm/.Main t321}'; "+
                "elif [ \"$FRONT\" = NEW_NIU ]; then echo '  topResumedActivity=ActivityRecord{abc u0 com.niu.cloud/.main.MainActivityNew t21410}'; fi\n"+
                "if [ \"${OLD:-YES}\" = YES ]; then echo ' Hist #0: ActivityRecord{efg u0 com.termux/.app.TermuxActivity t21409}'; fi\n"+
                "echo 'Display #103 (activities from top to bottom):'\n"+
                "echo '  topResumedActivity=ActivityRecord{xyz u0 com.google.android.projection.gearhead/.CarVirtualDeviceActivity t21405}'");
            script(dir,"pidof","case \"${PIDOF:-YES}\" in NO) exit 1;; MULTI) echo '123 124';; DUP) echo '123 123';; SHELL) echo '123 20442';; CHILD) echo '123 124';; *) echo 123;; esac");
            script(dir,"ps","case \"${PS_KIND:-ALL}:$*\" in NONE:*) exit 0;; NAME:*ARGS*) exit 1;; esac; printf 'PID NAME\\n123 com.niu.cloud\\n'; if [ \"${PS_KIND:-ALL}\" = CHILD ]; then printf '124 com.niu.cloud:pushcore\\n20442 sh -c pidof com.niu.cloud\\n'; fi");
            script(dir,"cat","case \"$1\" in */cmdline) [ \"${PROC_NAME:-com.niu.cloud}\" = MISSING ] && exit 1; if [ \"$1\" = /proc/124/cmdline ] && [ \"${PIDOF:-YES}\" = CHILD ]; then printf 'com.niu.cloud:pushcore\\000'; elif [ \"$1\" = /proc/20442/cmdline ]; then printf 'sh\\000'; else printf '%s\\000' \"${PROC_NAME:-com.niu.cloud}\"; fi;; "+
                "*/status) printf 'Uid:\\t%s\\t%s\\t%s\\t%s\\n' \"${PROC_UID:-10123}\" \"${PROC_UID:-10123}\" \"${PROC_UID:-10123}\" \"${PROC_UID:-10123}\";; "+
                "*) printf '123 (com.niu.cloud) S'; i=0; while [ \"$i\" -lt 18 ]; do printf ' 0'; i=$((i+1)); done; printf ' %s 0\\n' \"${TICKS:-456}\";; esac");
            script(dir,"am","printf '%s\\n' \"$*\" >> \"$MOCK_LOG\"; printf 'Status: ok\\nLaunchState: HOT\\n'");
            String restore=RootOps.restoreCommand(ORIGINAL,NIU,ID);
            String restoreAm="start -W --user 0 --display 0 --activity-reorder-to-front --activity-no-animation -n com.termux/.app.TermuxActivity";
            assertEquals(0,run(dir,restore,Map.of(),restoreAm));
            assertEquals(64,run(dir,restore,Map.of("FRONT","OTHER"),""));
            assertEquals(64,run(dir,restore,Map.of("FRONT","NEW_NIU"),""));
            assertEquals(62,run(dir,restore,Map.of("OLD","NO"),""));
            assertEquals(57,run(dir,restore,Map.of("TICKS","999"),""));
            assertEquals(61,run(dir,restore,Map.of("FRONT","NONE"),""));
            String stop=RootOps.stopTimedCommand(ID,false);
            String stopAm="force-stop --user 0 com.niu.cloud";
            assertEquals(0,run(dir,stop,Map.of("FRONT","TERMUX"),stopAm));
            assertEquals(63,run(dir,stop,Map.of(),""));
            assertEquals(63,run(dir,stop,Map.of("FRONT","NONE"),""));
            assertEquals(57,run(dir,stop,Map.of("FRONT","TERMUX","TICKS","999"),""));
            String fallback=RootOps.stopTimedCommand(ID,false,NIU);
            assertEquals(0,run(dir,fallback,Map.of(),stopAm));
            assertEquals(63,run(dir,fallback,Map.of("FRONT","NEW_NIU"),""));
            assertEquals(0,run(dir,RootOps.stopTimedCommand(ID,true),Map.of("FRONT","NONE","WAKE","Asleep"),stopAm));
            assertEquals(63,run(dir,RootOps.stopTimedCommand(ID,true),Map.of("FRONT","NONE","WAKE","Awake"),""));
            String start=RootOps.timedLauncherCommand("com.niu.cloud/com.niu.cloud.launch.WelComeActivity","android.intent.category.LAUNCHER",ORIGINAL);
            assertEquals(64,run(dir,start,Map.of("FRONT","OTHER"),""));
            assertEquals(0,run(dir,start,Map.of("FRONT","TERMUX"),
                "start -W --display 0 --activity-no-animation --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10000000 -n com.niu.cloud/com.niu.cloud.launch.WelComeActivity"));
            // V0.32: restoration must not depend on process visibility or start ticks.
            String restore32=RootOps.restoreTimedCommand(ORIGINAL,NIU);
            assertEquals(0,run(dir,restore32,Map.of("TICKS","999","PIDOF","NO","PS_KIND","NONE"),restoreAm));
            assertEquals(64,run(dir,restore32,Map.of("FRONT","OTHER"),""));
            assertEquals(62,run(dir,restore32,Map.of("OLD","NO"),""));
            String identity=RootOps.timedIdentityCommand(10123);
            String capture=identity+"[ \"$identity\" = '123:456' ] || exit 99; ";
            assertEquals(0,run(dir,capture+"[ \"$source\" = pidof ]",Map.of(),""));
            assertEquals(0,run(dir,capture+"[ \"$source\" = ps_args ]",Map.of("PIDOF","NO"),""));
            assertEquals(0,run(dir,capture+"[ \"$source\" = ps_name ]",Map.of("PIDOF","NO","PS_KIND","NAME"),""));
            assertEquals(72,run(dir,capture,Map.of("PIDOF","NO","PS_KIND","NONE"),""));
            assertEquals(73,run(dir,capture,Map.of("PIDOF","MULTI"),""));
            assertEquals(75,run(dir,capture,Map.of("PROC_NAME","MISSING"),""));
            assertEquals(72,run(dir,capture,Map.of("PROC_NAME","com.niu.cloud:push"),""));
            assertEquals(76,run(dir,capture,Map.of("PROC_NAME","sh"),""));
            assertEquals(0,run(dir,capture+"[ \"$children\" = 1 ]",Map.of("PIDOF","CHILD","PS_KIND","CHILD"),""));
            assertEquals(0,run(dir,capture+"[ \"$children\" = 0 ]",Map.of("PIDOF","DUP"),""));
            assertEquals(0,run(dir,capture+"[ \"$unrelated\" = 1 ]",Map.of("PIDOF","SHELL"),""));
            assertEquals(77,run(dir,capture,Map.of("PROC_UID","10124"),""));
            assertEquals(78,run(dir,capture,Map.of("TICKS","not_numeric"),""));
            String stop32=RootOps.stopTimedCommand(ID,10123,false,null);
            assertEquals(0,run(dir,stop32,Map.of("FRONT","TERMUX"),stopAm));
            assertEquals(0,run(dir,stop32,Map.of("FRONT","TERMUX","PIDOF","CHILD","PS_KIND","CHILD"),stopAm));
            assertEquals(73,run(dir,stop32,Map.of("FRONT","TERMUX","PIDOF","MULTI"),""));
            assertEquals(0,run(dir,stop32,Map.of("FRONT","TERMUX","PIDOF","NO","PS_KIND","NAME"),stopAm));
            assertEquals(57,run(dir,stop32,Map.of("FRONT","TERMUX","TICKS","999"),""));
            assertEquals(77,run(dir,stop32,Map.of("FRONT","TERMUX","PROC_UID","10124"),""));
            assertEquals(63,run(dir,stop32,Map.of(),""));
            assertEquals(0,run(dir,RootOps.stopTimedCommand(ID,10123,true,null),Map.of("FRONT","NONE","WAKE","Asleep"),stopAm));
            assertEquals(63,run(dir,RootOps.stopTimedCommand(ID,10123,false,NIU),Map.of("FRONT","NEW_NIU"),""));
        }finally{
            try(var files=Files.list(dir)){for(Path p:files.collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(p);}
            Files.deleteIfExists(dir);
        }
    }
    @Test public void proofWindowAndDiagnostics(){
        assertTrue(SmartPolicy.legacyRoute(true,true,false));
        assertFalse(SmartPolicy.legacyRoute(true,true,true));
        assertFalse(SmartPolicy.legacyRoute(true,false,false));
        assertFalse(SmartPolicy.legacyRoute(false,true,false));
        SmartPolicy old=new SmartPolicy(false);old.arm(0);assertTrue(old.armed);old.resetConnection();assertFalse(old.armed);
        assertTrue(RootOps.bornDuring("123:456",4550,4600,100));
        assertFalse(RootOps.bornDuring("123:456",5000,6000,100));
        assertFalse(RootOps.bornDuring("123:456",4000,4500,100));
        assertFalse(RootOps.bornDuring("123:456",4500,4600,-1));
        assertFalse(RootOps.bornDuring("123:99999999999999999999",4500,4600,100));
        RootOps.IdentityCheck missing=RootOps.parseTimedIdentity(new RootOps.Result("su",72,"",""));
        assertTrue(missing.retryable);assertEquals("NO_PID",missing.reason);
        RootOps.IdentityCheck wrong=RootOps.parseTimedIdentity(new RootOps.Result("su",77,"",""));
        assertFalse(wrong.retryable);assertEquals("UID_MISMATCH",wrong.reason);
        RootOps.IdentityCheck ok=RootOps.parseTimedIdentity(new RootOps.Result("su",0,"identity=123:456\nsource=pidof\n",""));
        assertEquals("123:456",ok.token);assertEquals("pidof",ok.reason);
        assertNull(RootOps.timedIdentityCommand(1012345));
        assertNull(RootOps.stopTimedCommand("123:456",0,false,null));
    }

}
