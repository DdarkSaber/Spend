package com.girish.expensetracker

import android.app.Application
import com.girish.expensetracker.data.Audit
import com.girish.expensetracker.data.PhoneBackup
import com.girish.expensetracker.data.Repo
import com.girish.expensetracker.data.Store
import kotlin.concurrent.thread

class SpendApp : Application() {
    lateinit var repo: Repo
        private set

    override fun onCreate() {
        super.onCreate()
        val store = Store(this)
        // Installed again: the data Android brought back is read before anything else looks at the store.
        runCatching { PhoneBackup.bringBack(this, store) }
        repo = Repo(store)
        thread(name = "tidy") { Audit.tidy(this) }
    }
}
