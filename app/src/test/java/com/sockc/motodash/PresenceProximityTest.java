package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class PresenceProximityTest {
    @Test public void distantNeverStarts(){PresenceProximity p=new PresenceProximity(false);for(int i=0;i<100;i++)assertFalse(p.sample(i*1000,-75,-60,3000));}
    @Test public void sustainedNearOnce(){PresenceProximity p=new PresenceProximity(false);assertFalse(p.sample(0,-50,-60,3000));assertFalse(p.sample(1000,-50,-60,3000));assertFalse(p.sample(2000,-50,-60,3000));assertTrue(p.sample(3000,-50,-60,3000));for(int i=4;i<80;i++)assertFalse(p.sample(i*1000,-50,-60,3000));}
    @Test public void staleGapDuplicateAndSpike(){PresenceProximity p=new PresenceProximity(false);assertFalse(p.sample(0,-50,-60,3000));assertFalse(p.sample(0,-50,-60,3000));assertFalse(p.sample(200,-50,-60,3000));assertFalse(p.sample(20000,-50,-60,3000));assertFalse(p.sample(21000,-80,-60,3000));assertFalse(p.latched);}
    @Test public void confirmedFarRearms(){PresenceProximity p=new PresenceProximity(true);for(int i=0;i<=30;i++)assertFalse(p.sample(i*1000,-85,-60,3000));assertFalse(p.latched);boolean triggered=false;for(int i=31;i<=45;i++)triggered|=p.sample(i*1000,-50,-60,3000);assertTrue(triggered);}
    @Test public void processRestartPreservesLatch(){PresenceProximity p=new PresenceProximity(true);for(int i=0;i<100;i++)assertFalse(p.sample(i*1000,-50,-60,3000));assertTrue(p.latched);}
}
