package com.openminis.app.admin

import android.app.admin.DeviceAdminReceiver

/**
 * [T-privilege-automation] Device-admin / Device-Owner target for Minis X Ultra.
 *
 * Provisioning is **explicit and user-confirmed only** — `minis-privilege owner`
 * prints exactly what `dpm set-device-owner
 * com.openminis.xultra/.admin.MinisDeviceAdminReceiver` does and refuses to run
 * without `--confirm`. It never calls `wipeData()` and never removes accounts.
 * The policy set declared in `res/xml/device_admin.xml` is deliberately minimal
 * (watch-login + force-lock): no wipe, no password-free factory reset.
 */
class MinisDeviceAdminReceiver : DeviceAdminReceiver()
