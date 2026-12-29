package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class PresenceRc817Test {
    @Test public void bindingRequiresActualSavedBms() {
        assertFalse(PresenceVisitGate.sameBms(null,"AA"));
        assertFalse(PresenceVisitGate.sameBms("","AA"));
        assertFalse(PresenceVisitGate.sameBms("AA",null));
        assertFalse(PresenceVisitGate.sameBms("AA","BB"));
        assertTrue(PresenceVisitGate.sameBms("AA","aa"));
    }
    @Test public void deliveryTicketRejectsReplaysExpiryAndClockRollback(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.NEAR);
        g.request(1000,"a");
        assertFalse(g.ticketFresh(999,"a"));
        assertFalse(g.ticketFresh(1000,"other"));
        assertTrue(g.ticketFresh(20999,"a"));
        assertFalse(g.ticketFresh(21000,"a"));
        assertTrue(g.started("a"));
        assertFalse(g.ticketFresh(2000,"a"));
        assertTrue(g.completed("a"));
        assertFalse(g.ticketFresh(2000,"a"));
    }
}
