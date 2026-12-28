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
            script(dir,"ps","printf 'PID NAME\\n123 com.niu.cloud\\n'");
            script(dir,"cat","printf '123 (com.niu.cloud) S'; i=0; while [ \"$i\" -lt 18 ]; do printf ' 0'; i=$((i+1)); done; printf ' %s 0\\n' \"${TICKS:-456}\"");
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
        }finally{
            try(var files=Files.list(dir)){for(Path p:files.collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(p);}
            Files.deleteIfExists(dir);
        }
    }
}
