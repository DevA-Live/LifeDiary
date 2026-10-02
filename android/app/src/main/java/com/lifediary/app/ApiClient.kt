package com.lifediary.app
import android.content.Context
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.UUID
import java.util.concurrent.TimeUnit
object ApiClient {
    fun create(context: Context, timeout: Long = 20): Retrofit {
        val prefs = context.getSharedPreferences("installation", 0)
        val id = prefs.getString("clientId", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("clientId", it).commit()
        }
        return Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL)
            .client(OkHttpClient.Builder().callTimeout(timeout, TimeUnit.SECONDS).readTimeout(timeout, TimeUnit.SECONDS)
                .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("X-Client-Id", id).build()) }.build())
            .addConverterFactory(GsonConverterFactory.create()).build()
    }
}

