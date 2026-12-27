package com.skynetemu.app.steamlibrary

import java.io.IOException

/** Steam no longer accepts the stored sign-in (the session ended): the person has to sign in again. */
class SessionEndedException : IOException("Steam ended your session. Sign in again in the Steam tab.")
