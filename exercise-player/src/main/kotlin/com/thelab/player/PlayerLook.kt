package com.thelab.player

/** Colors as 0xRRGGBB. [accent] is for the muscles that work, and [backdrop] for what is behind the body. */
data class PlayerLook(val backdrop: Int = 0x101010, val accent: Int = 0xff9a52, val body: Int = 0xccccce, val rim: Int = 0xffffff)
