package com.localchat.app

import android.app.Application

/**
 * Owns Lantern's durable conversation storage for the lifetime of the process.
 *
 * Activities may be destroyed and recreated while a generation coroutine is
 * finishing its final synchronous SQLite checkpoint. Keeping these shared
 * objects here prevents Activity teardown from closing storage underneath it.
 */
internal class LanternApplication : Application() {
    internal val conversationDatabase: LanternDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LanternDatabase(this)
    }

    internal val attachmentStore: AttachmentStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AttachmentStore(this)
    }

    internal val conversationRepository: ConversationRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        ConversationRepository(conversationDatabase, attachmentStore)
    }
}
