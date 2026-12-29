package com.sockc.motodash;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;

final class RootOps {
    private static final String PKG="com.niu.cloud";
    private static final String[] SU={"su","/system/bin/su","/system/xbin/su","/sbin/su"};
    private final File cache;
    private String selected;
    RootOps(File cache){this.cache=cache;}
    static final class Result {
        final String path, output, error; final int code;
        Result(String p,int c,String o,String e){path=p;code=c;output=o;error=e;}
        boolean ok(){return code==0;}
        boolean launched(){return ok()&&Pattern.compile("(?m)^Status: ok\\s*$").matcher(output).find()&&!output.contains("Error:")&&!output.contains("Exception");}
        boolean launchRequested(){return Pattern.compile("(?m)^md_launch_request=1$").matcher(output).find();}
        boolean preLaunchRejected(){
            Matcher m=Pattern.compile("(?m)^md_guard_rejected=([0-9]+)$").matcher(output);
            return !launchRequested()&&m.find()&&m.group(1).equals(Integer.toString(code))&&!m.find();
        }
        String guardPhase(){
            if(!preLaunchRejected())return "UNCONFIRMED";
            Matcher m=Pattern.compile("(?m)^md_guard_phase=([A-Z_]+)$").matcher(output);
            if(!m.find())return "LEGACY";
            String phase=m.group(1);return m.find()?"UNCONFIRMED":phase;
        }
        boolean coldLaunched(){return launched()&&Pattern.compile("(?m)^LaunchState: COLD\\s*$").matcher(output).find();}
        boolean root(){return ok()&&output.trim().equals("0");}
        String launchDiagnostic(){
            return "su="+path+" exit="+code+(error.isEmpty()?"":" error="+clean(error))+(output.isEmpty()?"":" output="+clean(output,900));
        }
        String diagnostic(boolean includeOutput){
            return "su="+path+" exit="+code+(error.isEmpty()?"":" error="+clean(error))+(includeOutput&&!output.isEmpty()?" output="+clean(output):"");
        }
    }
    static String clean(String s){return clean(s,240);}
    private static String clean(String s,int max){
        s=s.replaceAll("[\\r\\n\\t]+"," ").replaceAll("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}","[MAC]");
        return s.length()>max?s.substring(0,max):s;
    }
    private Result run(String command,int seconds){
        String[] choices=selected==null?SU:new String[]{selected};
        Result last=new Result("none",-2,"","su not found");
        for(String path:choices){
            File tmp=null;java.lang.Process proc=null;
            try{
                tmp=File.createTempFile("root-result-",".txt",cache);
                proc=new ProcessBuilder(path,"-c",command).redirectErrorStream(true).redirectOutput(tmp).start();
                selected=path;
                boolean done=proc.waitFor(seconds,TimeUnit.SECONDS);
                if(!done){proc.destroyForcibly();return new Result(path,-3,"","timeout");}
                String output;
                try(InputStream in=new FileInputStream(tmp)){
                    byte[] b=new byte[16384];int total=0,n;
                    while(total<b.length&&(n=in.read(b,total,b.length-total))>0)total+=n;
                    output=new String(b,0,total,java.nio.charset.StandardCharsets.UTF_8);
                }
                return new Result(path,proc.exitValue(),output,"");
            }catch(IOException e){last=new Result(path,-2,"",e.getClass().getSimpleName()+": "+e.getMessage());if(proc!=null)return last;}
            catch(InterruptedException e){Thread.currentThread().interrupt();return new Result(path,-4,"","interrupted");}
            catch(RuntimeException e){return new Result(path,-5,"",e.getClass().getSimpleName());}
            finally{if(proc!=null&&proc.isAlive())proc.destroyForcibly();if(tmp!=null)tmp.delete();}
        }
        return last;
    }
    Result check(){return run("id -u",20);}
    static boolean validLauncher(String component,String category){
        return component!=null&&component.matches("com\\.niu\\.cloud/[A-Za-z_$][A-Za-z0-9_$.]*")
            &&("android.intent.category.LAUNCHER".equals(category)||"android.intent.category.INFO".equals(category));
    }
    static String launcherCommand(String component,String category){
        if(!validLauncher(component,category))return null;
        // Exact public launcher from PackageManager only; quote even valid '$' in nested classes.
        return "am start -W --user 0 -a android.intent.action.MAIN -c "+category+" -f 0x10000000 -n '"+component+"'";
    }
    Result startOfficial(String component,String category){
        String command=launcherCommand(component,category);
        return command==null?new Result("none",-7,"","无合规公开启动入口"):run(command,20);
    }
    // Preserve the query exit status before parsing. A here-document expands
    // the captured value as input data, never as an exec argument or shell code.
    private static String snapshotInput(String variable){
        if(!variable.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException();
        return " <<MD_ROOT_SNAPSHOT\n$"+variable+"\nMD_ROOT_SNAPSHOT\n";
    }
    // Identity of the exact main process created by this cold launch. No raw proc data exported.
    // Re-check inside the same shell immediately before force-stop. Unavailable or changed => no stop.
    private static String identityCommand(){
        return "p=$(ps -A -o PID,NAME) || exit 51; "+
            "pid=$(awk '$2 == \""+PKG+"\" {n++; p=$1} END {if(n==1) print p; else exit 1}'"+snapshotInput("p")+") || exit 52; "+
            "case \"$pid\" in ''|*[!0-9]*) exit 53;; esac; "+
            "st=$(cat /proc/$pid/stat) || exit 54; "+
            "rest=${st##*) }; set -- $rest; [ $# -ge 20 ] || exit 55; shift 19; ticks=$1; "+
            "case \"$ticks\" in ''|*[!0-9]*) exit 56;; esac; "+
            "identity=$pid:$ticks; ";
    }
    static String parseIdentity(Result r){
        if(!r.ok())return null;
        Matcher m=Pattern.compile("(?m)^identity=([0-9]{1,10}:[0-9]{1,20})$").matcher(r.output);
        if(!m.find())return null;
        String token=m.group(1);
        return m.find()?null:token;
    }
    String captureIdentity(){return parseIdentity(run(identityCommand()+"printf 'identity=%s\\n' \"$identity\"",10));}
    static String stopOwnedCommand(String identity){
        if(identity==null||!identity.matches("[0-9]{1,10}:[0-9]{1,20}"))return null;
        return identityCommand()+"[ \"$identity\" = '"+identity+"' ] || exit 57; "+
            "power=$(dumpsys power) || exit 58; (grep -Eq '^[[:space:]]*mWakefulness=(Asleep|Dozing)[[:space:]]*$'"+snapshotInput("power")+") || exit 59; "+
            "am force-stop --user 0 "+PKG;
    }
    Result stopOwned(String identity){
        String cmd=stopOwnedCommand(identity);
        return cmd==null?new Result("none",-8,"","启动归属无法确认"):run(cmd,10);
    }
    /** Only the uniquely resumed user-0 task on physical display 0 is eligible. */
    static final class Task {
        final String pkg, component; final int id;
        Task(String c,int i){component=c;pkg=c.split("/",2)[0];id=i;}
        boolean niu(){return PKG.equals(pkg);}
        boolean valid(){return id>=0&&component.matches("[A-Za-z0-9_.]+/[A-Za-z_$.][A-Za-z0-9_$.]*");}
        boolean same(Task t){return t!=null&&id==t.id&&pkg.equals(t.pkg);}
        boolean exact(Task t){return same(t)&&component.equals(t.component);}
        String token(){return component+":"+id;}
    }
    static Task parseTask(Result r){
        if(!r.ok())return null;
        Matcher m=Pattern.compile("(?m)^front=([A-Za-z0-9_.]+/[A-Za-z_$.][A-Za-z0-9_$.]*):([0-9]{1,9})$").matcher(r.output);
        if(!m.find())return null;
        Task t=new Task(m.group(1),Integer.parseInt(m.group(2)));
        return m.find()?null:t;
    }
    // Physical display only. Some OEMs use mResumedActivity instead of
    // topResumedActivity. Only an unambiguous current task is safe to restore.
    private static String foregroundScript(){return foregroundScript(false);}
    private static String foregroundScript(boolean lockedFocus){
        // A focused-app fallback is only available inside a dark-screen guard,
        // never accepted as the current task while the phone is interactive.
        return (lockedFocus?darkPowerScript()+" || exit 63; ":"")+
            "activities=$(dumpsys activity activities) || exit 66; front=$(awk '"+
            "/^[[:space:]]*Display #[0-9]+/ {d=$2} "+
            "d==\"#0\" && /(topResumedActivity|mResumedActivity)=ActivityRecord/ {seen++; for(i=1;i<NF;i++) if($i==\"u0\"){p=$(i+1); t=$(i+2); sub(/^t/, \"\", t); sub(/}.*/, \"\", t); if(p ~ /^[A-Za-z0-9_.]+\\/[A-Za-z_$.][A-Za-z0-9_$.]*$/ && t ~ /^[0-9]+$/){v=p \":\" t; "+(lockedFocus?"if(p !~ /^(android|com\\.android\\.systemui|com\\.android\\.keyguard)\\//){if(!found[v]++) {n++; result=v}}":"if(!found[v]++) {n++; result=v}")+" valid++}}} "+
            (lockedFocus?"d==\"#0\" && /mFocusedApp=ActivityRecord/ {fs++; for(i=1;i<NF;i++) if($i==\"u0\"){p=$(i+1); t=$(i+2); sub(/^t/, \"\", t); sub(/}.*/, \"\", t); if(p ~ /^[A-Za-z0-9_.]+\\/[A-Za-z_$.][A-Za-z0-9_$.]*$/ && t ~ /^[0-9]+$/){v=p \":\" t; if(p !~ /^(android|com\\.android\\.systemui|com\\.android\\.keyguard)\\// && !focus[v]++){fn++; fr=v} fv++}}} ":"")+
            "END {if(seen){if(valid!=seen) exit 1; if(n==1) print result; "+(lockedFocus?"else if(n==0 && fn==1 && fv==fs) print fr; ":"")+"else exit 1} "+
            (lockedFocus?"else if(fn==1 && fv==fs) print fr; ":"")+
            "else exit 1}'"+snapshotInput("activities")+") || exit 61; ";
    }
    /** Force-stop proof must distinguish a recognized empty physical display
     * from absent, ambiguous, malformed or failed dumpsys. Neither an omitted
     * task line nor a second parse failure proves no user task. */
    static String guardedForegroundScript(boolean lockedFocus){return guardedForegroundScript(lockedFocus,true);}
    private static String guardedForegroundScript(boolean lockedFocus,boolean requireLegacyDark){
        return (lockedFocus&&requireLegacyDark?darkPowerScript()+" || exit 63; ":"")+
            "activities=$(dumpsys activity activities) || exit 66; "+
            "front=$(awk '"+
            "/^[[:space:]]*Display #[0-9]+/ {d=$2; if(d==\"#0\") physical++; next} "+
            "d==\"#0\" && /(topResumedActivity|mResumedActivity|mFocusedApp)=/ {"+
            "focus=($0 ~ /mFocusedApp=/); "+
            "if(focus) fs++; else rs++; "+
            "if($0 ~ /(topResumedActivity|mResumedActivity|mFocusedApp)=null[[:space:]]*$/){if(focus) fnil++; else rnil++; next} "+
            "ok=0; for(i=1;i<NF;i++) if($i==\"u0\"){p=$(i+1); t=$(i+2); sub(/^t/,\"\",t);sub(/}.*/,\"\",t); "+
            "if(p ~ /^[A-Za-z0-9_.]+\\/[A-Za-z_$.][A-Za-z0-9_$.]*$/ && t ~ /^[0-9]+$/){ok++; v=p \":\" t; "+
            "if(p ~ /^(android|com\\.android\\.systemui|com\\.android\\.keyguard)\\//){if(focus) fkey++; else rkey++} "+
            "else if(focus){if(!fseen[v]++){fc++; fr=v}} else if(!rseen[v]++){rc++; rr=v}}} "+
            "if(ok!=1) bad++; } "+
            "END{if(physical!=1 || bad || rc>1 || fc>1) exit 61; "+
            "if(rc==1){if(fc==1 && fr!=rr) exit 61; print rr; exit 0} "+
            (lockedFocus?"if(fc==1){print fr; exit 0} if(rs>0 && fs>0 && rs==rnil+rkey && fs==fnil+fkey && fnil==fs) exit 65; ":"if(rs>0 && rs==rnil) exit 65; ")+
            "exit 61}'"+snapshotInput("activities")+") || exit $?; ";
    }
    Task foreground(){return parseTask(run(foregroundScript()+"printf 'front=%s\\n' \"$front\"",5));}
    static final class TaskCheck {
        final Task task;final String reason,powerDetail;
        TaskCheck(Task t,String r){this(t,r,"");}
        TaskCheck(Task t,String r,String d){task=t;reason=r;powerDetail=d;}
    }
    TaskCheck foregroundTimedCheck(){
        Result r=run(guardedForegroundScript(false)+"printf 'front=%s\\n' \"$front\"",2);
        Task task=parseTask(r);
        return new TaskCheck(task,task!=null?"EXACT_PHYSICAL_TASK":r.code==65?"KNOWN_NO_PHYSICAL_TASK":r.code==61?"AMBIGUOUS_OR_UNRECOGNIZED_PHYSICAL_TASK":"ROOT_OR_PARSE_"+r.code);
    }
    Task foregroundTimed(){return foregroundTimedCheck().task;}
    Task lockedFocusTimed(){return parseTask(run(guardedForegroundScript(true)+"printf 'front=%s\\n' \"$front\"",2));}
    /** Launch-only portable shell power parser. Do not depend on OEM awk behavior,
     * and never infer the phone display from Android Auto's virtual power group.
     * Unknown, conflicting and transitional evidence fail closed. */
    static String launchPowerScript(boolean lockedDark){
        String parse=
            "wake=; hal=; group=; gw=; gi=; primary=0; "+
            "while IFS= read -r row || [ -n \"$row\" ]; do "+
            "raw=$row; row=${row#\"${row%%[![:space:]]*}\"}; row=${row%\"${row##*[![:space:]]}\"}; "+
            "case \"$row\" in "+
            "'Wakefulness Session Power Group powerGroupId: 0') primary=$((primary+1)); group=0; [ $primary -eq 1 ] || { echo PRIMARY_CONFLICT; exit; };; "+
            "'Wakefulness Session Power Group powerGroupId:'*) group=other;; "+
            "mWakefulnessChanging=*) case \"$raw\" in '   '*) continue;; esac; v=${row#*=}; case \"$v\" in true) echo TRANSITION; exit;; false) ;; *) echo TRANSITION_UNKNOWN; exit;; esac;; "+
            "mWakefulness=*|mWakefulness[[:space:]]*=*) case \"$raw\" in '   '*) continue;; esac; v=${row#*=}; v=${v#\"${v%%[![:space:]]*}\"}; "+
            "case \"$v\" in Awake|Asleep|Dozing|Dreaming) ;; *) echo GLOBAL_UNKNOWN; exit;; esac; "+
            "[ -z \"$wake\" ] || [ \"$wake\" = \"$v\" ] || { echo GLOBAL_CONFLICT; exit; }; wake=$v;; "+
            "mHalInteractiveModeEnabled=*|mHalInteractiveModeEnabled[[:space:]]*=*) case \"$raw\" in '   '*) continue;; esac; v=${row#*=}; v=${v#\"${v%%[![:space:]]*}\"}; "+
            "case \"$v\" in true|false) ;; *) echo HAL_UNKNOWN; exit;; esac; "+
            "[ -z \"$hal\" ] || [ \"$hal\" = \"$v\" ] || { echo HAL_CONFLICT; exit; }; hal=$v;; "+
            "'current wakefulness:'*) if [ \"$group\" = 0 ]; then v=${row#*:}; v=${v#\"${v%%[![:space:]]*}\"}; "+
            "case \"$v\" in 0) v=Asleep;; 1) v=Awake;; 2) v=Dreaming;; 3) v=Dozing;; *) echo PRIMARY_UNKNOWN; exit;; esac; "+
            "[ -z \"$gw\" ] || [ \"$gw\" = \"$v\" ] || { echo PRIMARY_CONFLICT; exit; }; gw=$v; fi;; "+
            "mIsInteractive:*|mIsInteractive=*) if [ \"$group\" = 0 ]; then v=${row#*[:=]}; v=${v#\"${v%%[![:space:]]*}\"}; "+
            "case \"$v\" in true|false) ;; *) echo PRIMARY_UNKNOWN; exit;; esac; "+
            "[ -z \"$gi\" ] || [ \"$gi\" = \"$v\" ] || { echo PRIMARY_CONFLICT; exit; }; gi=$v; fi;; "+
            "esac; done; "+
            "if [ -n \"$wake\" ]; then "+
            "[ -z \"$gw\" ] || [ \"$gw\" = \"$wake\" ] || { echo PRIMARY_GLOBAL_CONFLICT; exit; }; source=GLOBAL; "+
            "elif [ \"$primary\" = 1 ] && [ -n \"$gw\" ] && [ -n \"$gi\" ] && [ -n \"$hal\" ]; then wake=$gw; source=PRIMARY; "+
            "else echo MISSING_GLOBAL; exit; fi; "+
            "case \"$wake\" in Awake) expected=true;; Asleep|Dozing) expected=false;; Dreaming) echo GLOBAL_Dreaming; exit;; esac; "+
            "[ -z \"$hal\" ] || [ \"$hal\" = \"$expected\" ] || { echo HAL_MODE_CONFLICT; exit; }; "+
            "[ -z \"$gi\" ] || [ \"$gi\" = \"$expected\" ] || { echo PRIMARY_INTERACTIVE_CONFLICT; exit; }; "+
            "printf '%s_%s\\n' \"$source\" \"$wake\"";
        return "power=$(dumpsys power) || { echo md_power=QUERY_FAILED; exit 68; }; "+
            "wake=$( ( "+parse+" )"+snapshotInput("power")+") || { echo md_power=PARSER_FAILED; exit 67; }; "+
            "case \"$wake\" in GLOBAL_Awake|GLOBAL_Asleep|GLOBAL_Dozing|GLOBAL_Dreaming|PRIMARY_Awake|PRIMARY_Asleep|PRIMARY_Dozing) ;; "+
            "GLOBAL_UNKNOWN|GLOBAL_CONFLICT|HAL_UNKNOWN|HAL_CONFLICT|HAL_MODE_CONFLICT|TRANSITION|TRANSITION_UNKNOWN|PRIMARY_UNKNOWN|PRIMARY_CONFLICT|PRIMARY_GLOBAL_CONFLICT|PRIMARY_INTERACTIVE_CONFLICT|MISSING_GLOBAL) echo md_power=\"$wake\"; exit 67;; "+
            "*) echo md_power=PARSER_FAILED; exit 67;; esac; "+
            (lockedDark?"case \"$wake\" in *_Asleep|*_Dozing) ;; *) echo md_power=\"$wake\"; exit 63;; esac; ":"case \"$wake\" in *_Awake) ;; *) echo md_power=\"$wake\"; exit 63;; esac; ");
    }
    static String powerDiagnostic(Result r){
        Matcher m=Pattern.compile("(?m)^md_power=([A-Za-z_]{1,40})$").matcher(r.output);
        if(!m.find())return "";
        String detail=m.group(1);
        return m.find()?"AMBIGUOUS_DIAGNOSTIC":detail;
    }
    /** Same foreground proof used for the initial launch snapshot and final shell guard. */
    TaskCheck launchTaskCheck(boolean lockedDark){
        Result r=run(launchPowerScript(lockedDark)+"( "+guardedForegroundScript(lockedDark,false)+"printf 'front=%s\\n' \"$front\" ); task_rc=$?; "+launchPowerScript(lockedDark)+"exit $task_rc",3);
        Task task=parseTask(r);
        String reason=task!=null?"EXACT_PHYSICAL_TASK":r.code==65?"KNOWN_NO_PHYSICAL_TASK":
            r.code==63?"POWER_MODE_CHANGED":r.code==67?"POWER_UNRECOGNIZED":r.code==68?"POWER_QUERY_FAILED":
            r.code==61?"AMBIGUOUS_OR_UNRECOGNIZED_PHYSICAL_TASK":"ROOT_OR_PARSE_"+r.code;
        return new TaskCheck(task,reason,powerDiagnostic(r));
    }
    static String timedLauncherCommand(String component,String category,Task previous){return timedLauncherCommand(component,category,previous,false);}
    static String timedLauncherCommand(String component,String category,Task previous,boolean lockedFocus){
        String base=launcherCommand(component,category);
        if(base==null||previous==null&&!lockedFocus||previous!=null&&(!previous.valid()||previous.niu()))return null;
        String guard=launchPowerScript(lockedFocus);
        if(previous==null){
            // Only explicit empty physical task evidence on a confirmed dark phone.
            guard+="( "+guardedForegroundScript(true,false)+"true ); task_rc=$?; [ \"$task_rc\" = 65 ] || { [ \"$task_rc\" = 0 ] && exit 64; exit \"$task_rc\"; }; ";
        }else guard+=guardedForegroundScript(lockedFocus,false)+"[ \"$front\" = '"+previous.token()+"' ] || exit 64; ";
        guard+=launchPowerScript(lockedFocus);
        return guard+base.replace("am start -W ","am start -W --display 0 --activity-no-animation ");
    }
    Result startTimed(String component,String category,Task previous,boolean lockedFocus,int uid){
        String cmd=timedLauncherCommand(component,category,previous,lockedFocus);
        String guard=verifiedStoppedCommand(uid);
        return cmd==null||guard==null?new Result("none",-7,"","启动条件不可用"):run(timedLaunchWithClock(cmd,guard),20);
    }
    /** Read only known zygote USAP candidates before cold launch. A subsequently
     * specialized PID must match BOTH this birth identity and the app's verified UID/argv. */
    static String prewarmSnapshotCommand(){
        return "pool=$(ps -A -o PID,NAME 2>/dev/null | awk '$2 ~ /^usap(32|64)$/ {print $1}'); "+
            "set -- $pool; [ $# -le 32 ] || set --; "+
            "for p in \"$@\"; do case \"$p\" in ''|*[!0-9]*) continue;; esac; "+
            "name=$(cat /proc/$p/cmdline 2>/dev/null | tr '\\000' '\\n' | head -n 1); "+
            "case \"$name\" in usap32|usap64) ;; *) continue;; esac; "+
            "u=$(cat /proc/$p/status 2>/dev/null | awk '$1==\"Uid:\" {print $2 \":\" $3; exit}'); "+
            "[ \"$u\" = 0:0 ] || continue; "+
            "st=$(cat /proc/$p/stat 2>/dev/null) || continue; case \"$st\" in \"$p (\"*) ;; *) continue;; esac; "+
            "rest=${st##*) }; set -- $rest; [ $# -ge 20 ] || continue; pp=$2; "+
            "case \"$pp\" in ''|*[!0-9]*) continue;; esac; "+
            "parent=$(cat /proc/$pp/cmdline 2>/dev/null | tr '\\000' '\\n' | head -n 1); "+
            "case \"$parent\" in zygote|zygote32|zygote64) ;; *) continue;; esac; "+
            "pu=$(cat /proc/$pp/status 2>/dev/null | awk '$1==\"Uid:\" {print $2 \":\" $3; exit}'); "+
            "[ \"$pu\" = 0:0 ] || continue; shift 19; ticks=$1; "+
            "case \"$ticks\" in ''|*[!0-9]*) continue;; esac; printf 'md_prewarm=%s:%s\\n' \"$p\" \"$ticks\"; done; ";
    }
    static String bootClockCommand(String label){
        if(!label.matches("[a-z_]+"))throw new IllegalArgumentException();
        return "boot=$(cat /proc/uptime 2>/dev/null | awk 'NR==1 {print $1}'); "+
            "case \"$boot\" in ''|*[!0-9.]*) exit 82;; esac; printf '"+label+"=%s\\n' \"$boot\"; ";
    }
    static String timedLaunchWithClock(String cmd,String guard){
        int at=cmd.indexOf("am start ");
        if(at<0)throw new IllegalArgumentException();
        // Explicit marker proves that no launch command was entered. A root
        // timeout/ambiguous response cannot refund the persisted launch budget.
        String presentation=cmd.substring(0,at)+"true";
        return shellBirthCommand()+prewarmSnapshotCommand()+launchGate(guard,"OFFICIAL_STATE")+
            launchGate(presentation,"PRESENTATION")+
            launchGate(guard,"FINAL_OFFICIAL_STATE")+
            launchGate(bootClockCommand("md_boot_start")+"true","CLOCK")+
            launchGate(presentation,"FINAL_PRESENTATION")+
            "echo md_launch_request=1; "+cmd.substring(at)+"; launch_rc=$?; "+
            "( "+bootClockCommand("md_boot_end")+"true ) || true; exit $launch_rc";
    }
    private static String launchGate(String cmd,String phase){
        return "( "+cmd+" ); gate=$?; if [ $gate -ne 0 ]; then printf 'md_guard_phase="+phase+"\\nmd_guard_rejected=%s\\n' \"$gate\"; exit $gate; fi; ";
    }
    static String shellBirthCommand(){
        // $ is the just-created su command shell; validate its own stat start
        // time as an independently observable clock-domain calibration.
        return "st=$(cat /proc/$$/stat 2>/dev/null); case \"$st\" in \"$$ (\"*) rest=${st##*) }; set -- $rest; if [ $# -ge 20 ]; then shift 19; case \"$1\" in ''|*[!0-9]*) ;; *) printf 'md_shell_ticks=%s\\n' \"$1\";; esac; fi;; esac; ";
    }
    static long shellTicks(String output){
        Matcher m=Pattern.compile("(?m)^md_shell_ticks=([0-9]{1,19})$").matcher(output);
        if(!m.find())return -1;
        try{long t=Long.parseLong(m.group(1));return m.find()?-1:t;}catch(NumberFormatException e){return -1;}
    }
    static long bootClockMs(String output,String label){
        Matcher m=Pattern.compile("(?m)^"+label+"=([0-9]{1,12})\\.([0-9]{2,3})$").matcher(output);
        if(!m.find())return -1;
        long value=Long.parseLong(m.group(1))*1000L+Long.parseLong(m.group(2))*(m.group(2).length()==2?10:1);
        return m.find()?-1:value;
    }
    static java.util.Set<String> prewarmTokens(String output){
        java.util.Set<String> tokens=new java.util.HashSet<>();
        Matcher m=Pattern.compile("(?m)^md_prewarm=([0-9]{1,10}:[0-9]{1,20})$").matcher(output);
        while(m.find()){String id=m.group(1);if(!validCohort(id)||!tokens.add(id)||tokens.size()>32)return java.util.Collections.emptySet();}
        return tokens;
    }
    static String restoreCommand(Task before,Task owned,String identity){
        if(!validIdentity(identity))return null;
        return restoreCommandInternal(before,owned,identity,false);
    }
    // The just-confirmed cold launcher and exact physical task establish UI ownership;
    // process ownership is independently required for force-stop, not for returning UI.
    static String restoreTimedCommand(Task before,Task owned){
        return restoreCommandInternal(before,owned,null,false);
    }
    static String restoreLockedTimedCommand(Task before,Task owned){return restoreCommandInternal(before,owned,null,true);}
    private static String restoreCommandInternal(Task before,Task owned,String identity,boolean lockedFocus){
        if(before==null||!before.valid()||before.niu()||owned==null||!owned.valid()||!owned.niu())return null;
        String guard=identity==null?"[ \"$front\" = '"+owned.token()+"' ] || exit 64; ":"case \"$front\" in "+PKG+"/*:"+owned.id+") ;; *) exit 64;; esac; ";
        return foregroundScript(lockedFocus)+guard+
            "activities=$(dumpsys activity activities) || exit 66; (awk -v p='"+before.component+"' -v t='t"+before.id+"' '"+
            "/^[[:space:]]*Display #[0-9]+/ {d=$2} d==\"#0\" && /ActivityRecord/ {for(i=1;i<NF;i++) if($i==\"u0\"){x=$(i+1); y=$(i+2);sub(/}.*/, \"\",y);if(x==p&&y==t)found=1}} END{exit !found}'"+snapshotInput("activities")+") || exit 62; "+
            (identity==null?"":identityCommand()+"[ \"$identity\" = '"+identity+"' ] || exit 57; ")+
            foregroundScript(lockedFocus)+guard+
            "am start -W --user 0 --display 0 --activity-reorder-to-front --activity-no-animation -n '"+before.component+"'";
    }
    Result restore(Task before,Task owned,String identity){
        String cmd=restoreCommand(before,owned,identity);
        return cmd==null?new Result("none",-8,"","task unavailable"):run(cmd,5);
    }
    Result restoreTimed(Task before,Task owned){
        String cmd=restoreTimedCommand(before,owned);
        return cmd==null?new Result("none",-8,"","task unavailable"):run(cmd,3);
    }
    Result restoreLockedTimed(Task before,Task owned){
        String cmd=restoreLockedTimedCommand(before,owned);
        return cmd==null?new Result("none",-8,"","task unavailable"):run(cmd,3);
    }
    // pidof can return auxiliary/duplicate PIDs on some builds. The exact
    // /proc first argv and application UID decide whether a PID is the main or child.
    static String timedIdentityCommand(int uid){
        if(uid<10000||uid>=100000)return null;
        return "p=$(pidof "+PKG+" 2>/dev/null) || p=''; "+
            "a=$(ps -A -o PID,ARGS 2>/dev/null | awk '$2==\""+PKG+"\" || index($2,\""+PKG+":\")==1 {print $1}'); "+
            "n=$(ps -A -o PID,NAME 2>/dev/null | awk '$2==\""+PKG+"\" || index($2,\""+PKG+":\")==1 {print $1}'); "+
            "source=pidof; if [ -z \"$p\" ]; then source=ps_args; [ -n \"$a\" ] || source=ps_name; fi; "+
            "p=$(printf '%s\\n' \"$p\" \"$a\" \"$n\" | awk '{for(i=1;i<=NF;i++) if(!seen[$i]++) print $i}'); "+
            "set -- $p; [ $# -gt 0 ] || exit 72; [ $# -le 64 ] || exit 73; main=''; children=0; unrelated=0; missing=0; "+
            "for candidate in \"$@\"; do case \"$candidate\" in ''|*[!0-9]*) exit 74;; esac; "+
            "name=$(cat /proc/$candidate/cmdline | tr '\\000' '\\n' | head -n 1); "+
            "if [ -z \"$name\" ]; then missing=1; continue; fi; "+
            "case \"$name\" in '"+PKG+"') kind=main;; '"+PKG+":'*) kind=child;; *) unrelated=$((unrelated+1)); continue;; esac; "+
            "u=$(cat /proc/$candidate/status | awk '$1==\"Uid:\" {print $2 \":\" $3; exit}'); "+
            "[ -n \"$u\" ] || exit 75; [ \"$u\" = '"+uid+":"+uid+"' ] || exit 77; "+
            "if [ \"$kind\" = child ]; then children=$((children+1)); continue; fi; "+
            "[ -z \"$main\" ] || exit 73; main=$candidate; done; "+
            "[ \"$missing\" = 0 ] || exit 75; "+
            "if [ -z \"$main\" ]; then [ \"$unrelated\" = 0 ] || exit 76; exit 72; fi; pid=$main; "+
            "st=$(cat /proc/$pid/stat) || exit 75; case \"$st\" in \"$pid (\"*) ;; *) exit 78;; esac; "+
            "rest=${st##*) }; set -- $rest; [ $# -ge 20 ] || exit 78; shift 19; ticks=$1; "+
            "case \"$ticks\" in ''|*[!0-9]*) exit 78;; esac; identity=$pid:$ticks; ";
    }
    static final class IdentityCheck {
        final String token,reason;
        final boolean retryable;
        final long bootMs;
        IdentityCheck(String t,String r,boolean retry){this(t,r,retry,-1);}
        IdentityCheck(String t,String r,boolean retry,long boot){token=t;reason=r;retryable=retry;bootMs=boot;}
    }
    static IdentityCheck parseTimedIdentity(Result r){
        String t=parseIdentity(r);
        if(t!=null){
            Matcher source=Pattern.compile("(?m)^source=(pidof|ps_args|ps_name)$").matcher(r.output);
            Matcher counts=Pattern.compile("(?m)^children=([0-9]{1,2}) unrelated=([0-9]{1,2})$").matcher(r.output);
            String via=source.find()?source.group(1):"proc";
            return new IdentityCheck(t,via+(counts.find()?" main=1 children="+counts.group(1)+" excluded="+counts.group(2):""),false);
        }
        String reason;
        switch(r.code){
            case 72: reason="NO_PID";break;
            case 73: reason="MULTIPLE_PID";break;
            case 74: reason="BAD_PID";break;
            case 75: reason="PROC_NOT_READY";break;
            case 76: reason="CMDLINE_MISMATCH";break;
            case 77: reason="UID_MISMATCH";break;
            case 78: reason="STAT_INVALID";break;
            default: reason="ROOT_OR_PARSE_"+r.code;
        }
        return new IdentityCheck(null,reason,r.code==72||r.code==75||r.code==78||r.code==-3);
    }
    IdentityCheck captureTimedIdentity(int uid){
        String cmd=timedIdentityCommand(uid);
        if(cmd==null)return new IdentityCheck(null,"INVALID_UID",false);
        return parseTimedIdentity(run(cmd+"printf 'identity=%s\\nsource=%s\\nchildren=%s unrelated=%s\\n' \"$identity\" \"$source\" \"$children\" \"$unrelated\"",2));
    }
    /** Resolve a cold-launch cohort rather than insisting that Android exposes
     * exactly one main PID. Every main member is checked by argv, UID and
     * start ticks, and the canonical cohort must match again at force-stop. */
    static String timedCohortCommand(int uid){
        if(uid<10000||uid>=100000)return null;
        return "hits=$(pidof "+PKG+" 2>/dev/null); rc=$?; [ $rc -eq 0 ] || { [ $rc -eq 1 ] && [ -z \"$hits\" ]; } || exit 79; "+
            "rows=$(ps -A -o PID,NAME) || exit 79; "+
            "exact=$(awk '$2==\""+PKG+"\" || index($2,\""+PKG+":\")==1 {print $1}'"+snapshotInput("rows")+") || exit 79; "+
            "args=$(ps -A -o PID,ARGS 2>/dev/null) || args=''; "+
            "extra=$(awk '$2==\""+PKG+"\" || index($2,\""+PKG+":\")==1 {print $1}'"+snapshotInput("args")+") || exit 79; "+
            "p=$(printf '%s\\n' \"$hits\" \"$exact\" \"$extra\" | awk '{for(i=1;i<=NF;i++) if(!seen[$i]++) print $i}' | sort -n); "+
            "set -- $p; [ $# -gt 0 ] || exit 72; [ $# -le 64 ] || { echo candidates=$#; exit 80; }; "+
            "cohort=''; mains=0; children=0; excluded=0; candidates=$#; "+
            "for candidate in \"$@\"; do case \"$candidate\" in ''|*[!0-9]*) exit 74;; esac; "+
            "name=$(cat /proc/$candidate/cmdline | tr '\\000' '\\n' | head -n 1); "+
            "u=$(cat /proc/$candidate/status | awk '$1==\"Uid:\" {print $2 \":\" $3; exit}'); "+
            "[ -n \"$name\" ] && [ -n \"$u\" ] || exit 75; "+
            "case \"$name\" in '"+PKG+"') kind=main;; '"+PKG+":'*) kind=child;; *) "+
            "case \"$u\" in '"+uid+":'*|*':"+uid+"') exit 77;; esac; "+
            "printf '%s\\n' \"$exact\" \"$extra\" | grep -Fxq \"$candidate\" && exit 76; excluded=$((excluded+1)); continue;; esac; "+
            "[ \"$u\" = '"+uid+":"+uid+"' ] || exit 77; "+
            "if [ \"$kind\" = child ]; then children=$((children+1)); continue; fi; "+
            "st=$(cat /proc/$candidate/stat) || exit 75; case \"$st\" in \"$candidate (\"*) ;; *) exit 78;; esac; "+
            "rest=${st##*) }; set -- $rest; [ $# -ge 20 ] || exit 78; shift 19; ticks=$1; "+
            "case \"$ticks\" in ''|*[!0-9]*) exit 78;; esac; "+
            "mains=$((mains+1)); [ $mains -le 8 ] || { echo mains=$mains; exit 81; }; "+
            "cohort=${cohort:+$cohort,}$candidate:$ticks; done; "+
            "[ $mains -gt 0 ] || exit 72; ";
    }
    static boolean validCohort(String cohort){
        if(cohort==null||!cohort.matches("[0-9]{1,10}:[0-9]{1,20}(,[0-9]{1,10}:[0-9]{1,20}){0,7}"))return false;
        long previous=0;
        try{
            for(String member:cohort.split(",")){
                long pid=Long.parseLong(member.substring(0,member.indexOf(':')));
                long ticks=Long.parseLong(member.substring(member.indexOf(':')+1));
                if(pid<=previous||ticks<=0)return false;
                previous=pid;
            }
        }catch(NumberFormatException e){return false;}
        return true;
    }
    static IdentityCheck parseTimedCohort(Result r){
        if(r.ok()){
            Matcher m=Pattern.compile("(?m)^cohort=([^\\r\\n]+)$").matcher(r.output);
            Matcher counts=Pattern.compile("(?m)^mains=([0-9]+) children=([0-9]+) excluded=([0-9]+) candidates=([0-9]+)$").matcher(r.output);
            if(m.find()&&counts.find()){
                String group=m.group(1);
                if(validCohort(group)&&counts.group(1).equals(Integer.toString(group.split(",").length))&&counts.group(2).length()<=2&&counts.group(3).length()<=2&&counts.group(4).length()<=2&&Integer.parseInt(counts.group(1))+Integer.parseInt(counts.group(2))+Integer.parseInt(counts.group(3))==Integer.parseInt(counts.group(4))&&!m.find())
                    return new IdentityCheck(group,"COHORT main="+counts.group(1)+" children="+counts.group(2)+" excluded="+counts.group(3)+" candidates="+counts.group(4),false,bootClockMs(r.output,"md_boot_capture"));
            }
            return new IdentityCheck(null,"COHORT_PARSE",true);
        }
        if(r.code==79)return new IdentityCheck(null,"PROCESS_LIST_UNAVAILABLE",true);
        if(r.code==80)return new IdentityCheck(null,"CANDIDATE_LIMIT",true);
        if(r.code==81)return new IdentityCheck(null,"MAIN_LIMIT",true);
        IdentityCheck old=parseTimedIdentity(r);
        return new IdentityCheck(null,old.reason,old.retryable||r.code==73||r.code==76);
    }
    IdentityCheck captureTimedCohort(int uid){
        String cmd=timedCohortCommand(uid);
        if(cmd==null)return new IdentityCheck(null,"INVALID_UID",false);
        return parseTimedCohort(run(cmd+bootClockCommand("md_boot_capture")+"printf 'cohort=%s\\nmains=%s children=%s excluded=%s candidates=%s\\n' \"$cohort\" \"$mains\" \"$children\" \"$excluded\" \"$candidates\"",2));
    }
    // Sentinel MIN_VALUE means a different or ambiguous starttime clock.
    static long kernelStatOffset(long shellTicks,long hz,long bootStart,long elapsedStart,long elapsedEnd,long uptimeStart,long uptimeEnd){
        if(shellTicks<=0||hz<=0||hz>100000||shellTicks>Long.MAX_VALUE/1000||bootStart<0||
            elapsedStart<0||elapsedEnd<elapsedStart||uptimeStart<0||uptimeEnd<uptimeStart)return Long.MIN_VALUE;
        long birth=shellTicks*1000/hz;
        long rounding=(2000+hz-1)/hz+10; // tick plus /proc/uptime granularity
        boolean bootPlausible=birth>=bootStart-(elapsedEnd-elapsedStart)-rounding&&birth<=bootStart+rounding;
        long offset=elapsedStart-uptimeStart;
        if(bootPlausible&&(offset<=rounding||birth<uptimeStart-rounding||birth>uptimeEnd+rounding))return 0;
        // Only the independently measured suspend offset is eligible, and it
        // must remain stable across the wake-locked launch. No guessed offset.
        if(bootPlausible||offset<0||Math.abs((elapsedEnd-uptimeEnd)-offset)>20||
            birth<uptimeStart-rounding||birth>uptimeEnd+rounding||
            bootStart<elapsedStart-rounding||bootStart>elapsedEnd+rounding||
            birth+offset>bootStart+rounding)return Long.MIN_VALUE;
        return offset;
    }
    static final class BirthProof {
        final long elapsedMs;
        final String reason;
        final boolean prewarmed;
        BirthProof(long t,String r,boolean p){elapsedMs=t;reason=r;prewarmed=p;}
    }
    /** /proc stat field 22 and /proc/uptime are kernel boot-based. Compare in
     * that clock domain first, then map to elapsedRealtime using the bracketing
     * local measurements. No fixed offset or enlarged birth window.
     * USAP birth is NOT app specialization; use launch completion as a conservative
     * timer bound only for an exact pre-launch zygote snapshot match. */
    static BirthProof proveKernelBirth(String cohort,long bootStart,long bootEnd,long bootCapture,long hz,
            long elapsedStart,long elapsedLaunchEnd,long elapsedCaptureStart,long elapsedCaptureEnd,
            java.util.Set<String> prewarmed,long statOffset){
        if(statOffset==Long.MIN_VALUE||!validCohort(cohort)||hz<=0||hz>100000||bootStart<0||bootEnd<bootStart||bootCapture<bootEnd||
            elapsedStart<0||elapsedLaunchEnd<elapsedStart||elapsedCaptureStart<elapsedLaunchEnd||elapsedCaptureEnd<elapsedCaptureStart)
            return new BirthProof(-1,"KERNEL_CLOCK_UNAVAILABLE",false);
        long kernelLaunch=bootEnd-bootStart;
        long kernelSinceLaunch=bootCapture-bootEnd;
        // /proc/uptime's centisecond granularity is part of the clock
        // measurement, not a relaxation of the original process birth window.
        if(kernelLaunch>elapsedLaunchEnd-elapsedStart+20||
            kernelSinceLaunch+20<elapsedCaptureStart-elapsedLaunchEnd||
            kernelSinceLaunch>elapsedCaptureEnd-elapsedStart+20)
            return new BirthProof(-1,"CLOCK_DOMAIN_CONFLICT",false);
        long limit=Math.min(bootCapture,bootEnd+2500L), latest=-1;
        int pre=0,fresh=0,ordinal=0;
        StringBuilder detail=new StringBuilder();
        for(String member:cohort.split(",")){
            ordinal++;
            long ticks;
            try{ticks=Long.parseLong(member.substring(member.indexOf(':')+1));}catch(NumberFormatException e){return new BirthProof(-1,"TICK_CONVERSION_INVALID",false);}
            if(ticks>Long.MAX_VALUE/1000||statOffset<0||ticks*1000/hz>Long.MAX_VALUE-statOffset)return new BirthProof(-1,"TICK_CONVERSION_INVALID",false);
            long rawBirth=ticks*1000/hz+statOffset;
            long granularity=(2000+hz-1)/hz;
            if(rawBirth>=bootStart-granularity&&rawBirth<=limit+granularity){
                long birth=Math.max(bootStart,Math.min(limit,rawBirth));
                latest=Math.max(latest,Math.max(elapsedStart,elapsedCaptureEnd-(bootCapture-birth)));
                fresh++;
                detail.append(" #").append(ordinal).append("=NEW(").append(member.substring(member.indexOf(':')+1)).append(")");
            }else if(rawBirth<bootStart&&prewarmed!=null&&prewarmed.contains(member)){
                // Exact PID/start tick existed as verified root-owned USAP with
                // zygote parent before launch; after launch now verified app main.
                latest=Math.max(latest,elapsedLaunchEnd);pre++;
                detail.append(" #").append(ordinal).append("=USAP(").append(member.substring(member.indexOf(':')+1)).append(")");
            }else{
                return new BirthProof(-1,"BIRTH_OUTSIDE_WINDOW #"+ordinal+" ticks="+member.substring(member.indexOf(':')+1)+
                    " kernel="+bootStart+".."+limit+" hz="+hz,false);
            }
        }
        return new BirthProof(latest,"fresh="+fresh+" prewarm="+pre+" kernel="+bootStart+".."+limit+" capture="+bootCapture+" hz="+hz+" statOffset="+statOffset+detail,pre>0);
    }
    static boolean cohortBornDuring(String cohort,long start,long end,long hz){
        if(!validCohort(cohort))return false;
        for(String member:cohort.split(","))if(!bornDuring(member,start,end,hz))return false;
        return true;
    }
    static long cohortBirthElapsedMs(String cohort,long hz,long earliest,long latest){
        if(!validCohort(cohort))return -1;
        long birth=-1;
        for(String member:cohort.split(",")){
            long b=birthElapsedMs(member,hz,earliest,latest);
            if(b<0)return -1;
            birth=Math.max(birth,b);
        }
        return birth;
    }
    static String stopTimedCohortCommand(String cohort,int uid,boolean locked){
        String proof=timedCohortCommand(uid);
        if(proof==null||!validCohort(cohort))return null;
        String frontGuard="("+foregroundScript()+"case \"$front\" in "+PKG+"/*) exit 63;; *) exit 0;; esac)";
        return proof+"[ \"$cohort\" = '"+cohort+"' ] || exit 57; "+
            frontGuard+(locked?" || "+darkPowerScript():"")+" || exit 63; am force-stop --user 0 "+PKG;
    }
    Result stopTimedCohort(String cohort,int uid,boolean locked){
        String cmd=stopTimedCohortCommand(cohort,uid,locked);
        return cmd==null?new Result("none",-8,"","ownership unavailable"):run(cmd,5);
    }
    /** Permit only disappearance of a previously verified main. No new
     * member, PID reuse, empty cohort, or live-but-unclassified old PID. */
    static String survivingCohortGuard(String expected){
        if(!validCohort(expected))return null;
        return "owned_cohort='"+expected+"'; [ -n \"$cohort\" ] || exit 57; "+
            "for member in $(printf '%s' \"$cohort\" | tr ',' ' '); do "+
            "case \",$owned_cohort,\" in *,\"$member\",*) ;; *) exit 57;; esac; done; "+
            "removed=0; for member in $(printf '%s' \"$owned_cohort\" | tr ',' ' '); do "+
            "case \",$cohort,\" in *,\"$member\",*) ;; *) "+
            "pid=${member%%:*}; [ ! -e /proc/$pid ] || exit 57; removed=$((removed+1));; esac; done; "+
            "echo cohort_removed=$removed; ";
    }
    /** Dark cleanup may finish without a visible task. If a real NIU task
     * is visible, dark fallback is allowed only for the exact never-restored
     * cold-owned task; a user return after restoration is not cleanup. */
    static String stopTimedCohortGuardedCommand(String cohort,int uid,boolean locked,Task owned){
        String proof=timedCohortCommand(uid);
        if(proof==null||!validCohort(cohort)||owned!=null&&(!owned.valid()||!owned.niu()))return null;
        String normal="("+guardedForegroundScript(false)+"case \"$front\" in "+PKG+"/*) exit 63;; *) exit 0;; esac)";
        String guard=normal+" || exit 63; ";
        if(locked){
            String exact=owned==null?"":"'"+owned.token()+"') exit 0;; ";
            String focused="("+guardedForegroundScript(true)+"case \"$front\" in "+exact+PKG+"/*) exit 63;; *) exit 0;; esac)";
            // No permissive double-parse-failure path. Even when a normal
            // foreground is visible, verify the dark physical focus before
            // stopping; a keyguard can obscure the user's official task.
            guard=focused+"; second=$?; [ $second -eq 0 ] || [ $second -eq 65 ] || exit 63; "+
                darkPowerScript()+" || exit 63; ";
        }
        return proof+survivingCohortGuard(cohort)+guard+"am force-stop --user 0 "+PKG;
    }
    Result stopTimedCohortGuarded(String cohort,int uid,boolean locked,Task owned){
        String cmd=stopTimedCohortGuardedCommand(cohort,uid,locked,owned);
        return cmd==null?new Result("none",-8,"","ownership unavailable"):run(cmd,5);
    }
    // Android elapsedRealtime and proc starttime are boot-relative; sysconf provides
    // USER_HZ rather than assuming a kernel tick frequency. Allow two quantization ticks.
    static boolean bornDuring(String identity,long startMs,long endMs,long hz){
        if(!validIdentity(identity)||hz<=0||hz>100000||startMs<0||endMs<startMs||endMs>Long.MAX_VALUE/hz)return false;
        try{
            long ticks=Long.parseLong(identity.substring(identity.indexOf(':')+1));
            return ticks>=Math.max(0,startMs*hz/1000-2)&&ticks<=endMs*hz/1000+2;
        }catch(NumberFormatException e){return false;}
    }
    static long birthElapsedMs(String identity,long hz,long earliest,long latest){
        if(!validIdentity(identity)||hz<=0||hz>100000||earliest<0||latest<earliest)return -1;
        try{
            long ticks=Long.parseLong(identity.substring(identity.indexOf(':')+1));
            if(ticks>(Long.MAX_VALUE-hz+1)/1000)return -1;
            return Math.max(earliest,Math.min(latest,(ticks*1000+hz-1)/hz));
        }catch(NumberFormatException e){return -1;}
    }
    /** A foreground fallback is one-way: once NIU leaves the front or becomes ambiguous,
     * it cannot be reacquired by this automatic attempt. */
    static final class TimedForeground {
        private Task fallback;
        TimedForeground(Task owned,Result restore,Task after){
            // Explicit failure only. A timeout, changed task or uncertain success could
            // mean the restore actually happened and the user returned to NIU.
            if(owned!=null&&owned.niu()&&owned.valid()&&owned.exact(after)&&restore!=null&&
                (restore.code==62||(restore.code>=0&&restore.code!=57&&restore.code!=61&&restore.code!=64&&
                 !restore.launched()&&restore.output.contains("Error:"))))fallback=owned;
        }
        boolean observe(Task front,boolean lockedDark){
            if(fallback!=null&&!fallback.exact(front))fallback=null;
            return lockedDark||front!=null&&(!front.niu()||fallback!=null);
        }
        Task fallback(){return fallback;}
    }
    private static boolean validIdentity(String identity){return identity!=null&&identity.matches("[0-9]{1,10}:[0-9]{1,20}");}
    private static String darkPowerScript(){return "(power=$(dumpsys power) || exit 58; grep -Eq '^[[:space:]]*mWakefulness=(Asleep|Dozing)[[:space:]]*$'"+snapshotInput("power")+")";}
    static String stopTimedCommand(String identity,boolean locked){return stopTimedCommand(identity,locked,null);}
    static String stopTimedCommand(String identity,boolean locked,Task fallback){
        if(!validIdentity(identity)||fallback!=null&&(!fallback.valid()||!fallback.niu()))return null;
        // Fallback can only target the exact owned foreground component and task after
        // a failed restoration. Normal operation never stops a foreground NIU app.
        String frontGuard="("+foregroundScript()+"case \"$front\" in "+
            (fallback==null?"":"'"+fallback.token()+"') exit 0;; ")+PKG+"/*) exit 63;; *) exit 0;; esac)";
        // Verify identity and lastly the foreground, in the same shell.
        return identityCommand()+"[ \"$identity\" = '"+identity+"' ] || exit 57; "+
            frontGuard+(locked?" || "+darkPowerScript():"")+" || exit 63; am force-stop --user 0 "+PKG;
    }
    Result stopTimed(String identity,boolean locked,Task fallback){
        String cmd=stopTimedCommand(identity,locked,fallback);
        return cmd==null?new Result("none",-8,"","ownership unavailable"):run(cmd,10);
    }
    // New timed stop uses the same strict PID/cmdline/UID/starttime proof as capture,
    // with an independent, last-moment foreground guard.
    static String stopTimedCommand(String identity,int uid,boolean locked,Task fallback){
        String proof=timedIdentityCommand(uid);
        if(proof==null||!validIdentity(identity)||fallback!=null&&(!fallback.valid()||!fallback.niu()))return null;
        String frontGuard="("+foregroundScript()+"case \"$front\" in "+
            (fallback==null?"":"'"+fallback.token()+"') exit 0;; ")+PKG+"/*) exit 63;; *) exit 0;; esac)";
        return proof+"[ \"$identity\" = '"+identity+"' ] || exit 57; "+
            frontGuard+(locked?" || "+darkPowerScript():"")+" || exit 63; am force-stop --user 0 "+PKG;
    }
    Result stopTimed(String identity,int uid,boolean locked,Task fallback){
        String cmd=stopTimedCommand(identity,uid,locked,fallback);
        return cmd==null?new Result("none",-8,"","ownership unavailable"):run(cmd,5);
    }
    static final class State {
        final boolean verified;final String diagnostic;final boolean retryable;
        final String classification;final boolean processesGone;
        State(boolean v,String d){this(v,d,false);}
        State(boolean v,String d,boolean retry){this(v,d,retry,v?"STOPPED":retry?"TRANSIENT":"UNKNOWN",v);}
        State(boolean v,String d,boolean retry,String c,boolean gone){verified=v;diagnostic=d;retryable=retry;classification=c;processesGone=gone;}
    }
    static State parseState(Result r){
        Matcher stopped=Pattern.compile("(?m)^stopped=(true|false)$").matcher(r.output);
        Matcher processes=Pattern.compile("(?m)^processes=([0-9]+)$").matcher(r.output);
        if(!r.ok()||!stopped.find()||!processes.find())return new State(false,"核验不可用 "+r.diagnostic(false));
        boolean flag=stopped.group(1).equals("true");String count=processes.group(1);
        if(stopped.find()||processes.find())return new State(false,"核验结果有歧义");
        return new State(flag&&count.equals("0"),"stopped="+flag+" processes="+count+" "+r.diagnostic(false),false,
            flag&&count.equals("0")?"STOPPED":count.equals("0")?"PACKAGE_NOT_STOPPED":"RUNNING_OR_RESIDUAL",count.equals("0"));
    }
    private static String verifyCommand(){
        // Output only the stopped flag and exact official package process count, not the package dump.
        String cmd="x=$(dumpsys package "+PKG+" | grep -E '^ *User 0:' | grep -oE 'stopped=(true|false)' | head -n 1); "+
            "[ -n \"$x\" ] || exit 41; echo \"$x\"; "+
            "p=$(ps -A -o NAME) || exit 42; awk '$1 == \""+PKG+"\" || index($1,\""+PKG+":\")==1 {n++} END {print \"processes=\" (n+0)}'"+snapshotInput("p");
        return cmd;
    }
    State verify(){return parseState(run(verifyCommand(),10));}
    /** A pidof hit is a lead, never proof of a running official process.
     * An actual official main/child, same UID, missing proc data, or conflict
     * with exact ps entries all fail closed. No process is killed here. */
    static String verifiedStoppedCommand(int uid){
        if(uid<10000||uid>=100000)return null;
        return "user=$(dumpsys package "+PKG+" | grep -E '^ *User 0:' | head -n 1); x=$(printf '%s\\n' \"$user\" | grep -oE 'stopped=(true|false)' | head -n 1); "+
            "[ -n \"$x\" ] || exit 41; echo \"$x\"; printf '%s\\n' \"$user\" | grep -oE 'suspended=(true|false)' | head -n 1; "+
            "p=$(ps -A -o PID,NAME) || exit 42; "+
            "exact=$(awk '$2==\""+PKG+"\" || index($2,\""+PKG+":\")==1 {print $1}'"+snapshotInput("p")+") || exit 42; "+
            "hits=$(pidof "+PKG+" 2>/dev/null); status=$?; [ $status -eq 0 ] || { [ $status -eq 1 ] && [ -z \"$hits\" ]; } || exit 42; "+
            "candidates=$(printf '%s\\n' \"$exact\" \"$hits\" | awk '{for(i=1;i<=NF;i++) if(!seen[$i]++) print $i}'); "+
            "set -- $candidates; [ $# -le 64 ] || exit 44; official=0; excluded=0; main=0; push=0; child=0; "+
            "for candidate in \"$@\"; do case \"$candidate\" in ''|*[!0-9]*) exit 44;; esac; "+
            "name=$(cat /proc/$candidate/cmdline | tr '\\000' '\\n' | head -n 1); "+
            "u=$(cat /proc/$candidate/status | awk '$1==\"Uid:\" {print $2 \":\" $3; exit}'); "+
            "[ -n \"$name\" ] && [ -n \"$u\" ] || exit 44; "+
            "case \"$name\" in '"+PKG+"'|'"+PKG+":'*) [ \"$u\" = '"+uid+":"+uid+"' ] || exit 45; official=$((official+1)); case \"$name\" in '" + PKG + "') main=$((main+1));; '" + PKG + ":pushcore') push=$((push+1));; *) child=$((child+1));; esac;; "+
            "*) case \"$u\" in '"+uid+":'*|*':"+uid+"') exit 45;; esac; "+
            "printf '%s\\n' \"$exact\" | grep -Fxq \"$candidate\" && exit 45; excluded=$((excluded+1));; esac; done; "+
            "printf 'processes=%s\\nexcluded=%s\\nmain=%s pushcore=%s child=%s\\n' \"$official\" \"$excluded\" \"$main\" \"$push\" \"$child\"; "+
            "[ \"$x\" = stopped=true ] && [ \"$official\" = 0 ] || exit 43";
    }
    static State parseVerifiedStopped(Result r){
        if(r.code==43){
            boolean pushOnly=Pattern.compile("(?m)^main=0 pushcore=[1-9][0-9]* child=0$").matcher(r.output).find();
            boolean gone=Pattern.compile("(?m)^processes=0$").matcher(r.output).find();
            String state=pushOnly?"仅剩 pushcore · 继续只读观察":gone?"进程已退出 · 停止标记未核实":"官方未停止或存在真实进程";
            return new State(false,state+" "+clean(r.output),false,pushOnly?"PUSHCORE_ONLY":gone?"PACKAGE_NOT_STOPPED":"RUNNING_OR_RESIDUAL",gone);
        }
        if(r.code==44)return new State(false,"进程暂未稳定",true,"PROC_TRANSIENT",false);
        if(r.code==45)return new State(false,"进程身份/UID冲突",false,"IDENTITY_CONFLICT",false);
        if(!r.ok())return new State(false,"核验不可用 "+r.diagnostic(false),r.code==-3,"ROOT_OR_QUERY_"+r.code,false);
        State state=parseState(r);
        Matcher excluded=Pattern.compile("(?m)^excluded=([0-9]+)$").matcher(r.output);
        Matcher suspended=Pattern.compile("(?m)^suspended=(true|false)$").matcher(r.output);
        return new State(state.verified,state.diagnostic+(excluded.find()?" excluded="+excluded.group(1):"")+(suspended.find()?" suspended="+suspended.group(1):" suspended=unknown"),state.retryable,state.classification,state.processesGone);
    }
    State verifyTimed(int uid){
        String cmd=verifiedStoppedCommand(uid);
        return cmd==null?new State(false,"官方UID不可核验",false):parseVerifiedStopped(run(cmd,3));
    }
}

