package h.Hchat.hooks.items.secretfriend

object SecretFriendKeys {
    const val MASTER = "secret_friend_enabled"
    const val SF_DEBUG_SQL = "debug_sf_sql"
    const val SF_SHOW_MINUTES = "sf_show_minutes"
    const val SF_TRIPLE_TAP = "sf_triple_tap"
    const val DEFAULT_TRIPLE_TAP = true

    fun sfSurface(name: String): String = "sf_s_$name"
}
