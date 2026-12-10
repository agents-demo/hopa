package com.hopa.feature.car

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * The Android Auto entry point for HOPA Drive.
 *
 * The car host binds this service and asks for a [Session]. Everything the car
 * can see is a template from [HopaCarSession]; no accessibility service, overlay
 * or phone screen tree is exposed here.
 */
class HopaCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = HopaCarSession()
}
