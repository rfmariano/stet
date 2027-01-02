package it.rfmariano.stet

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.FileLibraryStorage
import it.rfmariano.stet.data.TasteGraphStore
import it.rfmariano.stet.data.UiPreferencesStore
import it.rfmariano.stet.data.source.AppleBooksClient
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.CompositeBookDiscoverySource
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.data.source.HttpJsonClient
import it.rfmariano.stet.data.source.OpenLibraryClient
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import it.rfmariano.stet.domain.discovery.EditionLocalizationRequest
import it.rfmariano.stet.domain.text.ReadingLanguagePolicy
import it.rfmariano.stet.model.BookSourcePreference
import java.io.File
import java.io.IOException
import java.util.Locale
import okhttp3.OkHttpClient

/**
 * Application entry point and manual DI container.
 * Shares a single OkHttpClient with a 20 MiB HTTP disk cache across Coil and all book sources (P8a).
 */
class StetApp : Application(), ImageLoaderFactory {

    lateinit var container: StetContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = StetContainer(this)
        container.uiPreferencesStore.applyStoredTheme()
    }

    override fun newImageLoader(): ImageLoader {
        val coverHttpClient = container.okHttpClient.newBuilder()
            .addInterceptor { chain ->
                val isLoaded = container.repository.isLoaded.value
                val coverSource = container.repository.snapshot.value.settings.coverSource
                if (!isLoaded || coverSource == BookSourcePreference.NONE) {
                    throw IOException("Remote cover loading disabled in offline-only mode")
                }
                chain.proceed(chain.request())
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(coverHttpClient)
            .crossfade(true)
            .build()
    }
}

class StetContainer(app: Application) {
    val okHttpClient: OkHttpClient = HttpJsonClient.createSharedOkHttpClient(app.cacheDir)
    val httpJsonClient: HttpJsonClient = HttpJsonClient(okHttpClient)

    val uiPreferencesStore: UiPreferencesStore = UiPreferencesStore(app)

    val repository: BookRepository = BookRepository(
        storage = FileLibraryStorage(File(app.filesDir, "stet_library.json")),
    )

    val tasteGraphStore: TasteGraphStore = TasteGraphStore(app.assets)

    val openLibraryClient: OpenLibraryClient = OpenLibraryClient(httpJsonClient)
    val appleBooksClient: AppleBooksClient = AppleBooksClient(httpJsonClient)
    val googleBooksClient: GoogleBooksClient = GoogleBooksClient(
        http = httpJsonClient,
        apiKeyProvider = { repository.snapshot.value.settings.googleBooksApiKey },
    )
    val discoverySource: BookDiscoverySource = CompositeBookDiscoverySource(
        openLibrary = openLibraryClient,
        appleBooks = appleBooksClient,
        googleBooks = googleBooksClient,
        searchSourceProvider = {
            if (repository.isLoaded.value) repository.snapshot.value.settings.searchSource else BookSourcePreference.NONE
        },
        coverSourceProvider = {
            if (repository.isLoaded.value) repository.snapshot.value.settings.coverSource else BookSourcePreference.NONE
        },
    )
    val previewResolver: PlayBooksPreviewResolver = PlayBooksPreviewResolver(
        http = httpJsonClient,
        apiKeyProvider = { repository.snapshot.value.settings.googleBooksApiKey },
        allowNetworkProvider = {
            repository.isLoaded.value &&
                repository.snapshot.value.settings.searchSource != BookSourcePreference.NONE
        },
        preferredLanguageProvider = {
            ReadingLanguagePolicy.resolve(
                books = repository.snapshot.value.books,
                explicitAppLanguage = uiPreferencesStore.state.value.language.languageTag,
                systemLocaleLanguage = Locale.getDefault().language,
            ).editionTargetLanguage
        },
        editionLocalizer = { title, author, workKey, targetLang ->
            val req = EditionLocalizationRequest(
                title = title,
                author = author,
                workKey = workKey,
                targetLanguage = targetLang,
            )
            if (workKey.isNotBlank() &&
                repository.snapshot.value.settings.searchSource != BookSourcePreference.NONE
            ) {
                openLibraryClient.localizeEdition(req)
                    ?: discoverySource.localizeEdition(req)
            } else {
                discoverySource.localizeEdition(req)
            }
        },
    )
}
