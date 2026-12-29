package com.sockc.motodash;

import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

public class VehicleRxRc812Test {
    @Test public void passiveFreshLinkIsBoundedAndRequiresMoving() {
        VehicleRxPolicy.FreshSession p=new VehicleRxPolicy.FreshSession();
        assertFalse(p.due(60000,1000,true,true,false));
        assertFalse(p.due(61000,1000,true,true,false));
        assertFalse(p.due(64000,1000,true,false,false));
        assertFalse(p.due(65000,1000,true,true,false));
        assertFalse(p.due(68000,1000,false,true,false));
        assertFalse(p.due(69000,1000,true,true,false));
        assertTrue(p.due(72000,1000,true,true,false));
        p.attempted();p.linkChanged();
        assertFalse(p.due(180000,80000,true,true,false));
        assertFalse(p.due(190000,80000,true,true,false));
        p.manualReset();
        assertFalse(p.due(190000,80000,true,true,true));
        assertFalse(p.due(200000,80000,true,true,false));
        assertTrue(p.due(203000,80000,true,true,false));
    }

    private static int shell(String expected,String current,Path fakeProc)throws Exception {
        String guard=RootOps.survivingCohortGuard(expected);
        assertNotNull(guard);
        String script="cohort='"+current+"'; "+guard.replace("/proc/$pid",fakeProc+"/$pid")+"exit 0";
        Process p=new ProcessBuilder("sh","-c",script).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        return p.waitFor();
    }
    @Test public void allowOnlyVerifiedSurvivingMainAndAbsentRemovedPid()throws Exception {
        Path tmp=Files.createTempDirectory("motodash-rc812-proc");
        try{
            assertEquals(0,shell("123:456,124:457","123:456,124:457",tmp));
            assertEquals(0,shell("123:456,124:457","124:457",tmp));
            assertEquals(0,shell("123:456,124:457","123:456",tmp));
            assertEquals(57,shell("123:456,124:457","",tmp));
            assertEquals(57,shell("123:456,124:457","124:458",tmp));
            assertEquals(57,shell("123:456,124:457","124:457,125:459",tmp));
            assertEquals(57,shell("123:456,124:457","1123:456",tmp));
            Files.createDirectory(tmp.resolve("123"));
            assertEquals(57,shell("123:456,124:457","124:457",tmp));
            Files.delete(tmp.resolve("123"));
            assertNull(RootOps.survivingCohortGuard("123:456,123:457"));
            String cmd=RootOps.stopTimedCohortGuardedCommand("123:456,124:457",10628,false,null);
            assertNotNull(cmd);
            assertTrue(cmd.contains("cohort_removed="));
            assertTrue(cmd.indexOf("cohort_removed=")<cmd.indexOf("am force-stop"));
            assertTrue(cmd.contains("exit 63"));
        }finally{Files.deleteIfExists(tmp.resolve("123"));Files.deleteIfExists(tmp);}
    }
}
