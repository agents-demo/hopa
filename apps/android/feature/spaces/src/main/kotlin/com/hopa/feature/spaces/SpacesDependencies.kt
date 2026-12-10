package com.hopa.feature.spaces

import com.hopa.spaces.SpaceGenerator
import com.hopa.spaces.SpaceStore

/** What the Spaces screens need from the app container. */
interface SpacesDependencies {
    val spaces: SpaceStore
    val spaceGenerator: SpaceGenerator
}
