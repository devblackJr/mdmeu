package com.mdmeu.agent.admin

/**
 * Primary DeviceAdminReceiver entry point exposed under com.mdmeu.agent.admin.mdmeuDeviceAdminReceiver
 * to match applicationId com.mdmeu.agent for QR provisioning and adb dpm set-device-owner.
 */
@Suppress("ClassName")
class mdmeuDeviceAdminReceiver : com.example.admin.mdmeuDeviceAdminReceiver()
