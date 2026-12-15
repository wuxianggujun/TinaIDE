package com.wuxianggujun.tinaide.ai.di

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.HttpHeaders
import io.pebbletemplates.pebble.PebbleEngine
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import io.requery.android.database.sqlite.SQLiteCustomExtension
import kotlinx.serialization.json.Json
import me.rerere.ai.provider.ProviderManager
import me.rerere.common.http.AcceptLanguageBuilder
import com.wuxianggujun.tinaide.ai.BuildConfig
import com.wuxianggujun.tinaide.ai.data.ai.AIRequestInterceptor
import com.wuxianggujun.tinaide.ai.data.ai.RequestLoggingInterceptor
import com.wuxianggujun.tinaide.ai.data.ai.transformers.AssistantTemplateLoader
import com.wuxianggujun.tinaide.ai.data.ai.GenerationHandler
import com.wuxianggujun.tinaide.ai.data.ai.transformers.TemplateTransformer
import com.wuxianggujun.tinaide.ai.data.datastore.SettingsStore
import com.wuxianggujun.tinaide.ai.data.db.AppDatabase
import com.wuxianggujun.tinaide.ai.data.db.fts.MessageFtsManager
import com.wuxianggujun.tinaide.ai.data.db.fts.SimpleDictManager
import com.wuxianggujun.tinaide.ai.data.db.migrations.Migration_6_7
import com.wuxianggujun.tinaide.ai.data.db.migrations.Migration_11_12
import com.wuxianggujun.tinaide.ai.data.db.migrations.Migration_13_14
import com.wuxianggujun.tinaide.ai.data.db.migrations.Migration_14_15
import com.wuxianggujun.tinaide.ai.data.db.migrations.Migration_15_16
import com.wuxianggujun.tinaide.ai.data.ai.mcp.McpManager
import com.wuxianggujun.tinaide.ai.data.sync.webdav.WebDavSync
import me.rerere.search.SearchService
import com.wuxianggujun.tinaide.ai.data.sync.S3Sync
import okhttp3.OkHttpClient
import org.koin.dsl.module
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val TAG = "DataSourceModule"

private fun configureSimpleTokenizer(context: Context, db: SupportSQLiteDatabase) {
    val dictDir = SimpleDictManager.extractDict(context)
    val cursor = db.query("SELECT jieba_dict(?)", arrayOf(dictDir.absolutePath))
    cursor.use {
        if (it.moveToFirst()) {
            val result = it.getString(0)
            val success = result?.trimEnd('/') == dictDir.absolutePath.trimEnd('/')
            if (!success) {
                android.util.Log.e(TAG, "jieba_dict failed: $result, path=${dictDir.absolutePath}")
            }
        }
    }
}

private fun createAiOpenHelperFactory(context: Context): RequerySQLiteOpenHelperFactory {
    val options = if (BuildConfig.ENABLE_SIMPLE_FTS_TOKENIZER) {
        listOf(
            RequerySQLiteOpenHelperFactory.ConfigurationOptions { sqliteOptions ->
                sqliteOptions.customExtensions.add(
                    SQLiteCustomExtension(
                        context.applicationInfo.nativeLibraryDir + "/libsimple",
                        null
                    )
                )
                sqliteOptions
            }
        )
    } else {
        emptyList()
    }

    return RequerySQLiteOpenHelperFactory(options)
}

private fun SupportSQLiteDatabase.createMessageFtsTable(useSimpleTokenizer: Boolean) {
    if (!useSimpleTokenizer && isMessageFtsUsingSimpleTokenizer()) {
        runCatching {
            execSQL("DROP TABLE IF EXISTS message_fts")
        }.onFailure { error ->
            android.util.Log.w(TAG, "failed to drop legacy simple message_fts table", error)
        }
    }

    val tokenizer = if (useSimpleTokenizer) "simple" else "unicode61"
    execSQL(
        """
        CREATE VIRTUAL TABLE IF NOT EXISTS message_fts USING fts5(
            text,
            node_id UNINDEXED,
            message_id UNINDEXED,
            conversation_id UNINDEXED,
            title UNINDEXED,
            update_at UNINDEXED,
            tokenize = '$tokenizer'
        )
        """.trimIndent()
    )
}

private fun SupportSQLiteDatabase.isMessageFtsUsingSimpleTokenizer(): Boolean {
    val cursor = query("SELECT sql FROM sqlite_master WHERE type='table' AND name='message_fts'")
    return cursor.use {
        if (!it.moveToFirst()) return@use false
        val sql = it.getString(0).orEmpty()
        "tokenize = 'simple'" in sql ||
            "tokenize='simple'" in sql ||
            "tokenize = \"simple\"" in sql ||
            "tokenize=\"simple\"" in sql
    }
}

val dataSourceModule = module {
    single {
        SettingsStore(context = get(), scope = get())
    }

    single {
        val context: Context = get()
        val databaseBuilder = Room.databaseBuilder(context, AppDatabase::class.java, "rikka_hub")
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(Migration_6_7, Migration_11_12, Migration_13_14, Migration_14_15, Migration_15_16)
            .openHelperFactory(createAiOpenHelperFactory(context))
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    if (BuildConfig.ENABLE_SIMPLE_FTS_TOKENIZER) {
                        configureSimpleTokenizer(context, db)
                    }
                    db.createMessageFtsTable(BuildConfig.ENABLE_SIMPLE_FTS_TOKENIZER)
                }
            })

        databaseBuilder.build()
    }

    single {
        AssistantTemplateLoader(settingsStore = get())
    }

    single {
        PebbleEngine.Builder()
            .loader(get<AssistantTemplateLoader>())
            .defaultLocale(Locale.getDefault())
            .autoEscaping(false)
            .build()
    }

    single { TemplateTransformer(engine = get(), settingsStore = get()) }

    single {
        get<AppDatabase>().conversationDao()
    }

    single {
        get<AppDatabase>().memoryDao()
    }

    single {
        get<AppDatabase>().genMediaDao()
    }

    single {
        get<AppDatabase>().messageNodeDao()
    }

    single {
        get<AppDatabase>().managedFileDao()
    }

    single {
        get<AppDatabase>().favoriteDao()
    }

    single {
        get<AppDatabase>().workspaceDao()
    }

    single {
        MessageFtsManager(get())
    }

    single { McpManager(settingsStore = get(), appScope = get(), filesManager = get()) }

    single {
        GenerationHandler(
            context = get(),
            providerManager = get(),
            json = get(),
            memoryRepo = get()
        )
    }

    single<OkHttpClient> {
        val acceptLang = AcceptLanguageBuilder.fromAndroid(get())
            .build()
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.MINUTES)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followSslRedirects(true)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val originalRequest = chain.request()
                val requestBuilder = originalRequest.newBuilder()
                    .addHeader(HttpHeaders.AcceptLanguage, acceptLang)

                if (originalRequest.header(HttpHeaders.UserAgent) == null) {
                    requestBuilder.addHeader(HttpHeaders.UserAgent, "TinaIDE-Android")
                }

                chain.proceed(requestBuilder.build())
            }
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val contentTypeHeader = request.header("Content-Type")
                if (
                    contentTypeHeader != null &&
                    contentTypeHeader.contains(";") &&
                    contentTypeHeader.substringBefore(";").trim().equals("application/json", ignoreCase = true)
                ) {
                    chain.proceed(
                        request.newBuilder()
                            .header("Content-Type", contentTypeHeader.substringBefore(";").trim())
                            .build()
                    )
                } else {
                    chain.proceed(request)
                }
            }
            .addNetworkInterceptor(RequestLoggingInterceptor())
            .addInterceptor(AIRequestInterceptor())
            .build().also { SearchService.init(it, get()) }
    }

    single {
        ProviderManager(client = get(), context = get())
    }

    single {
        WebDavSync(
            settingsStore = get(),
            json = get(),
            context = get(),
            httpClient = get()
        )
    }

    single<HttpClient> {
        HttpClient(OkHttp) {
            engine {
                config {
                    connectTimeout(20, TimeUnit.SECONDS)
                    readTimeout(10, TimeUnit.MINUTES)
                    writeTimeout(120, TimeUnit.SECONDS)
                    followSslRedirects(true)
                    followRedirects(true)
                    retryOnConnectionFailure(true)
                }
            }
        }
    }

    single {
        S3Sync(
            settingsStore = get(),
            json = get(),
            context = get(),
            httpClient = get()
        )
    }
}
