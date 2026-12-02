package io.legado.app.ui.main.bookshelf

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.data.entities.BookGroup

@Stable
data class BookGroupUi(
    val groupId: Long,
    val groupName: String,
    val cover: String?,
    val order: Int,
    val enableRefresh: Boolean,
    val show: Boolean,
    val bookSort: Int,
    val isPrivate: Boolean
)

fun BookGroup.toBookGroupUi() = BookGroupUi(
    groupId = groupId,
    groupName = groupName,
    cover = cover,
    order = order,
    enableRefresh = enableRefresh,
    show = show,
    bookSort = bookSort,
    isPrivate = isPrivate
)

private val defaultGroupLabels = mapOf(
    BookGroup.IdAll to ("全部" to R.string.all),
    BookGroup.IdLocal to ("本地" to R.string.local),
    BookGroup.IdAudio to ("音频" to R.string.audio),
    BookGroup.IdNetNone to ("网络未分组" to R.string.net_no_group),
    BookGroup.IdLocalNone to ("本地未分组" to R.string.local_no_group),
    BookGroup.IdManga to ("漫画" to R.string.manga),
    BookGroup.IdText to ("小说" to R.string.noval),
    BookGroup.IdError to ("更新失败" to R.string.update_book_fail),
    BookGroup.IdReading to ("在读" to R.string.is_reading),
    BookGroup.IdUnread to ("未读" to R.string.is_unread),
    BookGroup.IdReadFinished to ("已读" to R.string.is_read_finished),
    BookGroup.IdReadFinishedUpdate to ("连载已读" to R.string.is_read_finished_update),
    BookGroup.IdReadFinishedComplete to ("完本已读" to R.string.is_read_finished_complete),
)

@Composable
internal fun BookGroupUi.displayName(): String {
    val (defaultName, label) = defaultGroupLabels[groupId] ?: return groupName
    return if (groupName == defaultName) stringResource(label) else groupName
}
