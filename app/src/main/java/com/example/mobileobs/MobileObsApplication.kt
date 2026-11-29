package com.example.mobileobs

import android.app.Application
import com.example.mobileobs.data.local.MobileObsDatabase
import com.example.mobileobs.data.repository.StudioRepository
import com.example.mobileobs.engine.BroadcastEngine

class MobileObsApplication : Application() {

    lateinit var database: MobileObsDatabase
        private set

    lateinit var repository: StudioRepository
        private set

    lateinit var broadcastEngine: BroadcastEngine
        private set

    override fun onCreate() {
        super.onCreate()
        database = MobileObsDatabase.getInstance(this)
        repository = StudioRepository(applicationContext, database)
        broadcastEngine = BroadcastEngine(applicationContext, repository)
        broadcastEngine.initialize()
    }
}
