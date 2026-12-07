package com.agydroid.app

import android.app.Application
import android.content.Context
import com.agydroid.app.agent.AgentOrchestrator
import com.agydroid.app.data.storage.MarkdownSkillStore
import com.agydroid.app.data.storage.SecureConfigStore

class AgyContainer(context: Context) {
    private val appContext = context.applicationContext
    val configStore = SecureConfigStore(appContext)
    val skillStore = MarkdownSkillStore(appContext)
    val orchestrator = AgentOrchestrator(appContext, configStore, skillStore)
}

class AgyDroidApplication : Application() {
    lateinit var container: AgyContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AgyContainer(this)
    }
}
