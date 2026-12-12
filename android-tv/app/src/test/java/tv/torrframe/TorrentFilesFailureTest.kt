package tv.torrframe

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.features.library.TorrentFilesIssue
import tv.torrframe.features.library.noVideoFiles
import tv.torrframe.features.torrentsearch.data.TorrentSearchActions
import tv.torrframe.features.torrentsearch.presentation.TorrentSearchViewModel
import tv.torrserve.torrentsearch.engine.TorrentSearchEngine
import tv.torrserve.torrentsearch.model.TorrentIdentity
import tv.torrserve.torrentsearch.model.TorrentResult

@OptIn(ExperimentalCoroutinesApi::class)
class TorrentFilesFailureTest {
    @Test fun noInventoryIsNotEvidenceOfUnsupportedFiles() {
        assertEquals(TorrentFilesIssue.Unavailable, noVideoFiles(emptyList()).issue)
    }

    @Test fun extensionsComeFromFilenamesAndAreCaseInsensitiveAndUnique() {
        val files = listOf("S01/episode.EXE", "episode.exe", "data\\helper.DLL", "doc.gs", "folder.mp4/README")
            .mapIndexed { index, name -> TorrentFile(index, name, 1) }
        val problem = noVideoFiles(files)
        assertEquals(TorrentFilesIssue.Unsupported, problem.issue)
        assertTrue(problem.hasFilesWithoutExtension)
        assertEquals(listOf("dll", "exe", "gs"), problem.extensions)
        assertEquals(R.string.library_files_mixed_extensions, problem.resource)
        assertEquals(".dll, .exe, .gs", problem.formatArgs().single())
        assertTrue(files.none { it.isVideo })
        assertTrue(TorrentFile(1, "episode.MKV", 1).isVideo)
    }

    @Test fun waitingForFilesThenFailingKeepsTheSelectedRelease() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val models = ViewModelStore()
        Dispatchers.setMain(dispatcher)
        try {
            val hash = "1".repeat(40)
            val selected = TorrentResult("test", "Test", "Film", 10, magnet = TorrentIdentity.magnet(hash))
            val added = mutableListOf<TorrentResult>()
            val inventory = CompletableDeferred<List<TorrentFile>>()
            val actions = object : TorrentSearchActions {
                override suspend fun add(row: TorrentResult): String {
                    added += row
                    return hash
                }

                override suspend fun files(hash: String): List<TorrentFile> {
                    assertEquals(selected.infoHash, hash)
                    return inventory.await()
                }
            }
            val vm = TorrentSearchViewModel(TorrentSearchEngine(emptyList(), dispatcher = dispatcher),
                actions, SavedStateHandle())
            models.put("search", vm)
            vm.act(selected, watch = true)
            runCurrent()
            assertTrue(vm.state.value.loadingFiles)
            assertNull(vm.state.value.fileProblem)

            val problem = noVideoFiles(listOf(TorrentFile(1, "episode.exe", 100)))
            inventory.completeExceptionally(problem)
            advanceUntilIdle()
            assertFalse(vm.state.value.loadingFiles)
            assertSame(problem, vm.state.value.fileProblem)
            assertEquals(listOf(selected), added)
            assertEquals(setOf(selected.key), vm.state.value.added)
            assertNull(vm.state.value.play)
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }
}
