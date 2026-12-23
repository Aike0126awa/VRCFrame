@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.vrcframe.app.ui.picker

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vrcframe.app.R
import com.vrcframe.app.data.media.MediaStoreExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GalleryPhotoItem(
    val id: Long,
    val uri: Uri,
    val bucketName: String,
    val dateModifiedSec: Long,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaStoreGalleryPicker(
    onDismiss: () -> Unit,
    onConfirmSelection: (List<Uri>) -> Unit,
    maxSelection: Int = 20,
) {
    val context = LocalContext.current
    var allPhotos by remember { mutableStateOf<List<GalleryPhotoItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedBucket by remember { mutableStateOf<String?>(null) }
    val selectedOrder = remember { mutableStateListOf<Long>() }
    val thumbnailCache = remember { LruCache<Long, Bitmap>(96) }

    LaunchedEffect(Unit) {
        isLoading = true
        allPhotos = queryMediaStorePhotos(context)
        isLoading = false
    }

    val buckets = remember(allPhotos) {
        allPhotos.groupingBy { it.bucketName }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }
    }

    val visiblePhotos = remember(allPhotos, selectedBucket) {
        if (selectedBucket == null) {
            allPhotos
        } else {
            allPhotos.filter { it.bucketName == selectedBucket }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
                    }
                },
                title = {
                    Text(
                        if (selectedOrder.isEmpty()) {
                            stringResource(R.string.picker_title_empty)
                        } else {
                            stringResource(R.string.picker_title_selected, selectedOrder.size)
                        }
                    )
                },
                actions = {
                    TextButton(
                        enabled = selectedOrder.isNotEmpty(),
                        onClick = {
                            val map = allPhotos.associateBy { it.id }
                            val uris = selectedOrder.mapNotNull { map[it]?.uri }
                            if (uris.isNotEmpty()) {
                                onConfirmSelection(uris)
                            }
                        },
                    ) {
                        val confirmLabel = stringResource(R.string.picker_confirm)
                        Text(
                            text = if (selectedOrder.isEmpty()) confirmLabel else "$confirmLabel (${selectedOrder.size})",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (buckets.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        FilterChip(
                            selected = selectedBucket == null,
                            onClick = { selectedBucket = null },
                            label = { Text(stringResource(R.string.picker_all_albums, allPhotos.size)) },
                        )
                    }
                    items(buckets, key = { it.first }) { (bucket, count) ->
                        FilterChip(
                            selected = selectedBucket == bucket,
                            onClick = { selectedBucket = bucket },
                            label = { Text("$bucket ($count)") },
                        )
                    }
                }
            }

            if (isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
            } else if (visiblePhotos.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.picker_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 110.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(visiblePhotos, key = { it.id }) { item ->
                        val selectionIdx = selectedOrder.indexOf(item.id)
                        GalleryPhotoTile(
                            item = item,
                            selectionNumber = if (selectionIdx >= 0) selectionIdx + 1 else null,
                            thumbnailCache = thumbnailCache,
                            onClick = {
                                if (selectionIdx >= 0) {
                                    selectedOrder.remove(item.id)
                                } else if (selectedOrder.size < maxSelection) {
                                    selectedOrder.add(item.id)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryPhotoTile(
    item: GalleryPhotoItem,
    selectionNumber: Int?,
    thumbnailCache: LruCache<Long, Bitmap>,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(initialValue = thumbnailCache.get(item.id), key1 = item.id) {
        if (value == null) {
            val loaded = loadPhotoThumbnail(context, item.id, item.uri)
            if (loaded != null) {
                thumbnailCache.put(item.id, loaded)
                value = loaded
            }
        }
    }

    val isSelected = selectionNumber != null
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.22f))
                    .border(3.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium),
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Black.copy(alpha = 0.42f)
                    }
                )
                .border(1.5.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selectionNumber != null) {
                Text(
                    text = selectionNumber.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

private suspend fun queryMediaStorePhotos(context: Context): List<GalleryPhotoItem> =
    withContext(Dispatchers.IO) {
        val result = mutableListOf<GalleryPhotoItem>()
        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.IS_PENDING,
            )
        } else {
            @Suppress("DEPRECATION")
            arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DATE_MODIFIED,
            )
        }

        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Images.Media.IS_PENDING} = 0"
        } else {
            null
        }
        val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val bucketIdx = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val pathIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                }
                val dateIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    if (idIdx < 0) continue
                    val path = if (pathIdx >= 0) cursor.getString(pathIdx).orEmpty() else ""
                    if (path.contains(MediaStoreExporter.OUTPUT_SUBFOLDER, ignoreCase = true)) {
                        continue
                    }

                    val id = cursor.getLong(idIdx)
                    val bucket = if (bucketIdx >= 0) {
                        cursor.getString(bucketIdx).orEmpty().ifBlank { "其他" }
                    } else {
                        "其他"
                    }
                    val dateMod = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id,
                    )
                    result.add(GalleryPhotoItem(id, uri, bucket, dateMod))
                }
            }
        }
        result
    }

private suspend fun loadPhotoThumbnail(
    context: Context,
    id: Long,
    uri: Uri,
): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(uri, Size(320, 320), null)
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Thumbnails.getThumbnail(
                context.contentResolver,
                id,
                MediaStore.Images.Thumbnails.MINI_KIND,
                null,
            )
        }
    }.getOrNull()
}
