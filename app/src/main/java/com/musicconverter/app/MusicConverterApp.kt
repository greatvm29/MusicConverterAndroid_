package com.musicconverter.app

import android.app.Application

class MusicConverterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Converter.init(this)
    }
}
