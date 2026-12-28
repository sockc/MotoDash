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
    // Identity of the exact main process created by this cold launch. No raw proc data exported.
    // Re-check inside the same shell immediately before force-stop. Unavailable or changed => no stop.
    private static String identityCommand(){
        return "p=$(ps -A -o PID,NAME) || exit 51; "+
            "pid=$(printf '%s\\n' \"$p\" | awk '$2 == \""+PKG+"\" {n++; p=$1} END {if(n==1) print p; else exit 1}') || exit 52; "+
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
            "power=$(dumpsys power) || exit 58; printf '%s\\n' \"$power\" | grep -Eq '^[[:space:]]*mWakefulness=(Asleep|Dozing)[[:space:]]*$' || exit 59; "+
            "am force-stop --user 0 "+PKG;
    }
    Result stopOwned(String identity){
        String cmd=stopOwnedCommand(identity);
        return cmd==null?new Result("none",-8,"","启动归属无法确认"):run(cmd,10);
    }
    static final class State {
        final boolean verified;final String diagnostic;
        State(boolean v,String d){verified=v;diagnostic=d;}
    }
    static State parseState(Result r){
        Matcher stopped=Pattern.compile("(?m)^stopped=(true|false)$").matcher(r.output);
        Matcher processes=Pattern.compile("(?m)^processes=([0-9]+)$").matcher(r.output);
        if(!r.ok()||!stopped.find()||!processes.find())return new State(false,"核验不可用 "+r.diagnostic(false));
        boolean flag=stopped.group(1).equals("true");String count=processes.group(1);
        if(stopped.find()||processes.find())return new State(false,"核验结果有歧义");
        return new State(flag&&count.equals("0"),"stopped="+flag+" processes="+count+" "+r.diagnostic(false));
    }
    State verify(){
        // Output only the stopped flag and exact official package process count, not the package dump.
        String cmd="x=$(dumpsys package "+PKG+" | grep -E '^ *User 0:' | grep -oE 'stopped=(true|false)' | head -n 1); "+
            "[ -n \"$x\" ] || exit 41; echo \"$x\"; "+
            "p=$(ps -A -o NAME) || exit 42; printf '%s\\n' \"$p\" | awk '$1 == \""+PKG+"\" || index($1,\""+PKG+":\")==1 {n++} END {print \"processes=\" (n+0)}'";
        return parseState(run(cmd,10));
    }
}


