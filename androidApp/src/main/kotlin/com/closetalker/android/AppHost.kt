package com.closetalker.android

import android.content.Context
import com.closetalker.core.identity.AndroidKeystoreDeviceKeyStorage
import com.closetalker.core.identity.AndroidLocalIdentityStore

/**
 * Keeps one [DirectChatController] for the whole process, so chats survive the screen closing
 * while [BackgroundConnectionService] runs. Main thread only.
 */
object AppHost {
    private var current: DirectChatController? = null

    fun controller(context: Context): DirectChatController = current ?: run {
        val app = context.applicationContext
        DirectChatController.create(
            context = app,
            identityStore = AndroidLocalIdentityStore(app),
            localDeviceId = AndroidKeystoreDeviceKeyStorage(app).getOrCreateKeyPairs().deviceId,
        ).also { current = it }
    }

    fun controllerIfCreated(): DirectChatController? = current

    /** The device ID comes from the keys, so an identity reset needs a new controller. */
    fun discardController() {
        current?.close()
        current = null
    }
}
