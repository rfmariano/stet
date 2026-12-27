package it.rfmariano.stet.data

import it.rfmariano.stet.model.LibrarySnapshot

class InMemoryLibraryStorage(
    private var current: LibrarySnapshot = LibrarySnapshot(),
) : LibraryStorage {
    var saveCount: Int = 0
        private set

    override suspend fun load(): LibrarySnapshot = current

    override suspend fun save(snapshot: LibrarySnapshot) {
        current = snapshot
        saveCount++
    }
}
