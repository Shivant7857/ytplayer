package org.schabi.newpipe.fragments.list.playlist

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.download.BulkDownloadHelper
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.dialog.PlaylistAppendDialog
import org.schabi.newpipe.local.dialog.PlaylistDialog
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.util.MultiSelectActionBar
import org.schabi.newpipe.util.NavigationHelper

/**
 * Shared horizontal bulk-action drawer binder for both remote PlaylistFragment
 * and LocalPlaylistFragment when the user long-presses into Multi-Select mode.
 */
object PlaylistMultiSelectHelper {

    @JvmStatic
    @JvmOverloads
    fun bindPlaylistBar(
        fragment: Fragment,
        actionBar: MultiSelectActionBar?,
        fm: FragmentManager?,
        playlistName: String?,
        allItems: List<StreamInfoItem>,
        selectedItems: List<StreamInfoItem>,
        onClose: () -> Unit,
        onToggleSelectAll: () -> Unit,
        onRemoveSelected: (() -> Unit)? = null
    ) {
        if (actionBar == null) return
        val ctx = fragment.context ?: return
        val visible = selectedItems.isNotEmpty()
        val allSelected = allItems.isNotEmpty() && selectedItems.size >= allItems.size

        val actions = ArrayList<MultiSelectActionBar.DrawerAction>()

        // 1. Start in BG All (plays all selected streams sequentially in Background Audio)
        actions.add(
            MultiSelectActionBar.DrawerAction("Start in BG", R.drawable.ic_headset) {
                val queue = SinglePlayQueue(selectedItems, 0)
                NavigationHelper.playOnBackgroundPlayer(ctx, queue, true)
                Toast.makeText(
                    ctx,
                    "Playing ${selectedItems.size} tracks in background",
                    Toast.LENGTH_SHORT
                ).show()
                onClose()
            }
        )

        // 2. Play All Video sequentially
        actions.add(
            MultiSelectActionBar.DrawerAction("Play All", R.drawable.ic_play_arrow) {
                val act = fragment.activity as? androidx.appcompat.app.AppCompatActivity
                val queue = SinglePlayQueue(selectedItems, 0)
                if (act != null) {
                    NavigationHelper.playOnMainPlayer(act, queue)
                } else {
                    NavigationHelper.playOnMainPlayer(ctx, queue, false)
                }
                onClose()
            }
        )

        // 3. Play Next in queue
        actions.add(
            MultiSelectActionBar.DrawerAction("Play Next", R.drawable.ic_playlist_play) {
                NavigationHelper.enqueueNextOnPlayer(ctx, SinglePlayQueue(selectedItems, 0))
                Toast.makeText(
                    ctx,
                    "Added ${selectedItems.size} to queue next",
                    Toast.LENGTH_SHORT
                ).show()
                onClose()
            }
        )

        // 4. Bulk Download (into Series / Playlist or Audio folder)
        actions.add(
            MultiSelectActionBar.DrawerAction("Download", R.drawable.ic_file_download) {
                BulkDownloadHelper.showBulkDownloadSheet(
                    context = ctx,
                    items = selectedItems,
                    playlistName = playlistName
                ) {
                    onClose()
                }
            }
        )

        // 5. Save to Playlist
        actions.add(
            MultiSelectActionBar.DrawerAction("Save Playlist", R.drawable.ic_playlist_add) {
                val targetFm = fm ?: fragment.parentFragmentManager
                val entities = selectedItems.map { StreamEntity(it) }
                PlaylistDialog.createCorrespondingDialog(ctx, entities) { dialog ->
                    dialog.show(
                        targetFm,
                        if (dialog is PlaylistAppendDialog) "append_playlist" else "create_playlist"
                    )
                }
                onClose()
            }
        )

        // 6. Bulk Share Links
        actions.add(
            MultiSelectActionBar.DrawerAction("Share", R.drawable.ic_share) {
                shareBulkLinks(ctx, playlistName, selectedItems)
                onClose()
            }
        )

        // 7. Remove from Local Playlist (only provided by LocalPlaylistFragment)
        if (onRemoveSelected != null) {
            actions.add(
                MultiSelectActionBar.DrawerAction(
                    label = "Remove",
                    iconRes = R.drawable.ic_delete,
                    isDestructive = true
                ) {
                    onRemoveSelected.invoke()
                }
            )
        }

        actionBar.bind(
            visible = visible,
            selectedCount = selectedItems.size,
            allSelected = allSelected,
            onClose = onClose,
            onToggleSelectAll = onToggleSelectAll,
            actions = actions
        )
    }

    private fun shareBulkLinks(
        context: Context,
        playlistName: String?,
        items: List<StreamInfoItem>
    ) {
        val text = buildString {
            if (!playlistName.isNullOrBlank()) appendLine(playlistName).appendLine()
            items.forEachIndexed { idx, item ->
                append(idx + 1).append(". ").append(item.name).append('\n')
                append(item.url).append("\n\n")
            }
        }.trim()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${items.size} videos"))
    }
}
