package com.netsight.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanButtonRoutePolicyTest {

    @Test
    fun showsOnlyOnMyOrdersPage() {
        assertTrue(ScanButtonRoutePolicy.shouldShow("/m/orders"))
        assertTrue(ScanButtonRoutePolicy.shouldShow("/m/orders/"))
        assertTrue(ScanButtonRoutePolicy.shouldShow(" /m/orders "))
    }

    @Test
    fun hidesOnOtherMobilePages() {
        assertFalse(ScanButtonRoutePolicy.shouldShow(null))
        assertFalse(ScanButtonRoutePolicy.shouldShow(""))
        assertFalse(ScanButtonRoutePolicy.shouldShow("/m/home"))
        assertFalse(ScanButtonRoutePolicy.shouldShow("/m/login"))
        assertFalse(ScanButtonRoutePolicy.shouldShow("/m/order/513"))
        assertFalse(ScanButtonRoutePolicy.shouldShow("/m/dispatch"))
        assertFalse(ScanButtonRoutePolicy.shouldShow("/m/inspections"))
        assertFalse(ScanButtonRoutePolicy.shouldShow("/m/device-scan"))
        assertFalse(ScanButtonRoutePolicy.shouldShow("/m/orders-extra"))
    }
}