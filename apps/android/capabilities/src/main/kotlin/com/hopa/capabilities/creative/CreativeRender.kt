package com.hopa.capabilities.creative

import java.io.File

/**
 * One shot, two files: the render to show and the cut-out it came from. The
 * cut-out is kept so the person can remove a leftover (a cable, a monitor
 * edge) and re-compose without shooting again.
 */
data class CreativeRender(val render: File, val cutout: File)
