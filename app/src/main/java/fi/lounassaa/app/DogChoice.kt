package fi.lounassaa.app

/**
 * Where the Christmas dog goes when tapped (build 136). A 7 % chance of the cabin and a 7 % chance of
 * chasing the reindeer even with presents left; otherwise as before: a present if one is left, then the
 * reindeer if it is there, then the cabin. A trip that is not possible falls back to the usual order.
 */
object DogChoice {
    enum class Go { GIFT, DEER, CABIN, NONE }

    const val CABIN_CHANCE = 0.07
    const val DEER_CHANCE = 0.07

    /** [roll] is uniform in 0…1. */
    fun pick(roll: Double, giftLeft: Boolean, deerHere: Boolean, cabin: Boolean): Go {
        if (roll < CABIN_CHANCE && cabin) return Go.CABIN
        if (roll >= CABIN_CHANCE && roll < CABIN_CHANCE + DEER_CHANCE && deerHere) return Go.DEER
        return when {
            giftLeft -> Go.GIFT
            deerHere -> Go.DEER
            cabin -> Go.CABIN
            else -> Go.NONE
        }
    }
}
