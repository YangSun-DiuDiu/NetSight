package com.netsight.mobile

/**
 * 原生扫码悬浮按钮显示策略：仅在「我的工单」页面显示，其余 H5 页面全部隐藏。
 */
object ScanButtonRoutePolicy {

    private const val ORDERS_PATH = "/m/orders"

    fun shouldShow(path: String?): Boolean {
        val normalized = path?.trim()?.trimEnd('/') ?: return false
        return normalized == ORDERS_PATH
    }
}