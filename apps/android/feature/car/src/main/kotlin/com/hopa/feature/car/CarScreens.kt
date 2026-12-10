package com.hopa.feature.car

import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template

/** Small shared template builders so every car state carries the HOPA mark. */
object CarScreens {
    fun message(
        carContext: CarContext,
        title: String,
        @DrawableRes icon: Int = R.drawable.hopa_mascot,
        loading: Boolean = false,
        headerAction: Action = Action.APP_ICON,
        actions: List<Action> = emptyList(),
    ): Template {
        val builder = MessageTemplate.Builder(title)
            .setHeaderAction(headerAction)
            .setLoading(loading)
        if (!loading) {
            builder.setIcon(CarBrand.icon(carContext, icon))
        }
        actions.forEach { builder.addAction(it) }
        return builder.build()
    }
}
