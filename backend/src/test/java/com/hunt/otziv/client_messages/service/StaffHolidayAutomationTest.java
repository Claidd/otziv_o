package com.hunt.otziv.client_messages.service;

import com.hunt.otziv.client_messages.model.ClientMessageScenario;
import com.hunt.otziv.config.settings.api.BackgroundAutomationSettings;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
        named = "OTZIV_STAFF_DAYS_OFF", matches = "2027-01-01,2027-01-02,2027-01-03,2027-01-04,2027-01-05,2027-01-06")
class StaffHolidayAutomationTest {
    @Test
    void everyScenarioWaitsEvenInsideDeliveryWindowAndResumesWithSettings() {
        var planner = new ClientMessageSlotPlanner();
        var times = new ClientMessageTime();
        var settings = mock(BackgroundAutomationSettings.class);
        when(settings.getBooleanFreshFailClosed(anyString(), eq(true))).thenReturn(true);
        var back = LocalDate.of(2027, 1, 7);
        var firstSlot = back.atTime(10, 0);
        assertEquals(firstSlot, planner.nextAllowedAt(back.minusDays(7).atTime(22, 0)));
        for (int i = 6; i >= 1; i--) {
            var noon = back.minusDays(i).atTime(11, 30);
            assertFalse(planner.isAllowedNow(noon));
            assertEquals(firstSlot, planner.nextAllowedAt(noon));
            assertEquals(back.atTime(12, 15), planner.nextAllowedAt(noon, "12:15-13:45"));
            assertFalse(ClientMessageAutomationPolicy.masterAllowed(settings, times.toStorageTime(noon)));
            for (var scenario : ClientMessageScenario.values()) {
                assertFalse(ClientMessageAutomationPolicy.allowed(settings, scenario, times.toStorageTime(noon)));
            }
        }
        assertFalse(planner.isAllowedNow(firstSlot.minusSeconds(1)));
        assertTrue(planner.isAllowedNow(firstSlot));
        for (var scenario : ClientMessageScenario.values()) {
            assertTrue(ClientMessageAutomationPolicy.allowed(settings, scenario, times.toStorageTime(firstSlot)));
        }
        when(settings.getBooleanFreshFailClosed(anyString(), eq(true))).thenReturn(false);
        assertFalse(ClientMessageAutomationPolicy.masterAllowed(settings, times.toStorageTime(firstSlot)));
    }
}
