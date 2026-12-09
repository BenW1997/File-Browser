package com.example.filebrowser

import android.app.Application

class FileBrowserApplication : Application() {
    // View models are provided via viewModel() in MainActivity; no application-level VM.
    override fun onCreate() {
        super.onCreate()
        // Initialize storage provider and trash repository here if needed
    }
}