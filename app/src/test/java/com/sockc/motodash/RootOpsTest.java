package com.sockc.motodash;
import org.junit.Test;
public class RootOpsTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    @Test public void regression(){
        check(new RootOps.Result("su",0,"0\n","").root());
        check(!new RootOps.Result("su",1,"0\n","denied").root());
        check(!new RootOps.Result("su",0,"2000","").root());
        check(RootOps.parseState(new RootOps.Result("su",0,"stopped=true\nprocesses=0\n","")).verified);
        check(!RootOps.parseState(new RootOps.Result("su",0,"stopped=false\nprocesses=0\n","")).verified);
        check(!RootOps.parseState(new RootOps.Result("su",0,"stopped=true\nprocesses=1\n","")).verified);
        check(!RootOps.parseState(new RootOps.Result("su",42,"stopped=true\nprocesses=0\n","")).verified);
        check(!RootOps.parseState(new RootOps.Result("su",0,"stopped=true\n","")).verified);
        check(!RootOps.clean("AA:BB:CC:DD:EE:FF").contains("AA:BB"));
        check(new RootOps.Result("su",0,"Starting: Intent {}\nStatus: ok\nActivity: com.niu.cloud/.Main\n","").launched());
        check(!new RootOps.Result("su",0,"Error: Activity not started","").launched());
        check(!new RootOps.Result("su",0,"Status: timeout","").launched());
        check(!new RootOps.Result("su",1,"Status: ok","").launched());
        String launch="android.intent.category.LAUNCHER", info="android.intent.category.INFO";
        check(RootOps.validLauncher("com.niu.cloud/com.niu.cloud.MainActivity",launch));
        check(RootOps.validLauncher("com.niu.cloud/com.niu.cloud.Main$Alias",info));
        check(RootOps.launcherCommand("com.niu.cloud/com.niu.cloud.Main$Alias",info).endsWith("-n 'com.niu.cloud/com.niu.cloud.Main$Alias'"));
        check(!RootOps.validLauncher("com.other/com.other.Main",launch));
        check(!RootOps.validLauncher("com.niu.cloud/com.niu.cloud.Main;id",launch));
        check(!RootOps.validLauncher("com.niu.cloud/com.niu.cloud.Main", "BROKEN"));
        check(RootOps.launcherCommand(null,launch)==null);
        check(RootOps.launcherCommand("com.niu.cloud/com.niu.cloud.Main",null)==null);
        System.out.println("PASS root result and stopped-state parsing");
    }
}

