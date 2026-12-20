package com.emre.ototv

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator

class EmreCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        return object : Session() {
            override fun onCreateScreen(intent: Intent): Screen {
                return EmreCarScreen(carContext)
            }
        }
    }
}

class EmreCarScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle("IPTV Canlı Yayın")
                    .addText("Kategori ve kanal listesini aç")
                    .setOnClickListener { openMode("IPTV", "IPTV açılıyor...") }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle("YouTube")
                    .addText("Tam ekran video oynatıcı")
                    .setOnClickListener { openMode("YT", "YouTube açılıyor...") }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle("YouTube Music")
                    .addText("Müzik ve çalma listeleri")
                    .setOnClickListener { openMode("MUSIC", "YouTube Music açılıyor...") }
                    .build()
            )

        return ListTemplate.Builder()
            .setTitle("Emre Oto TV")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())
            .build()
    }

    private fun openMode(mode: String, msg: String) {
        CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
        val intent = Intent(carContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("start_mode", mode)
        }
        carContext.startActivity(intent)
    }
}
