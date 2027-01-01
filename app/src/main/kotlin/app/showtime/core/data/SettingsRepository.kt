package app.showtime.core.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import app.showtime.core.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

interface SettingsRepository {
    val settings: StateFlow<AppSettings>

    /** True once [settings] holds what was stored, not the defaults. The first picture waits for it. */
    val loaded: StateFlow<Boolean>
    suspend fun update(f: (AppSettings) -> AppSettings)
}

internal object SettingsSerializer : Serializer<AppSettings> {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    override val defaultValue = AppSettings()

    override suspend fun readFrom(input: InputStream): AppSettings = try {
        json.decodeFromString(AppSettings.serializer(), input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Settings cannot be read", e)
    }

    override suspend fun writeTo(t: AppSettings, output: OutputStream) {
        output.write(json.encodeToString(AppSettings.serializer(), t).encodeToByteArray())
    }
}

class DataStoreSettingsRepository(file: File, scope: CoroutineScope) : SettingsRepository {
    private val store: DataStore<AppSettings> = DataStoreFactory.create(
        serializer = SettingsSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler { AppSettings() },
        scope = scope,
        produceFile = { file },
    )

    override val settings = MutableStateFlow(AppSettings())
    override val loaded = MutableStateFlow(false)

    init {
        scope.launch {
            store.data.collect {
                // In this order, so nobody sees "loaded" with the defaults.
                settings.value = it
                loaded.value = true
            }
        }
    }

    override suspend fun update(f: (AppSettings) -> AppSettings) {
        store.updateData(f)
    }
}
