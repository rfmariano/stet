package it.rfmariano.stet

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import it.rfmariano.stet.data.BookRepository
import it.rfmariano.stet.data.FileLibraryStorage
import it.rfmariano.stet.data.TasteGraphStore
import it.rfmariano.stet.data.source.AppleBooksClient
import it.rfmariano.stet.data.source.BookDiscoverySource
import it.rfmariano.stet.data.source.CompositeBookDiscoverySource
import it.rfmariano.stet.data.source.GoogleBooksClient
import it.rfmariano.stet.data.source.HttpJsonClient
import it.rfmariano.stet.data.source.OpenLibraryClient
import it.rfmariano.stet.data.source.PlayBooksPreviewResolver
import java.io.File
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
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(container.okHttpClient)
            .crossfade(true)
            .build()
}

class StetContainer(app: Application) {
    val okHttpClient: OkHttpClient = HttpJsonClient.createSharedOkHttpClient(app.cacheDir)
    val httpJsonClient: HttpJsonClient = HttpJsonClient(okHttpClient)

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
    val previewResolver: PlayBooksPreviewResolver = PlayBooksPreviewResolver(
        http = httpJsonClient,
        apiKeyProvider = { repository.snapshot.value.settings.googleBooksApiKey },
    )
    val discoverySource: BookDiscoverySource = CompositeBookDiscoverySource(
        openLibrary = openLibraryClient,
        appleBooks = appleBooksClient,
        googleBooks = googleBooksClient,
        searchSourceProvider = { repository.snapshot.value.settings.searchSource },
        coverSourceProvider = { repository.snapshot.value.settings.coverSource },
    )
}
