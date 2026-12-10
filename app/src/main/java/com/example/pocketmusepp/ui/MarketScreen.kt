package com.example.pocketmusepp.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import com.example.pocketmusepp.R
import com.example.pocketmusepp.Accent
import com.example.pocketmusepp.DefaultModelBadge
import com.example.pocketmusepp.Muted
import com.example.pocketmusepp.Symbol
import com.example.pocketmusepp.SymbolView
import com.example.pocketmusepp.TextModel
import com.example.pocketmusepp.download.TextModelState
import com.example.pocketmusepp.download.TextStage
import com.example.pocketmusepp.SurfaceRaised
import com.example.pocketmusepp.TextMain
import com.example.pocketmusepp.auth.AuthOperation
import com.example.pocketmusepp.auth.AuthState
import com.example.pocketmusepp.catalog.*
import com.example.pocketmusepp.download.InstallRequest
import com.example.pocketmusepp.download.BundledDreamShaper
import com.example.pocketmusepp.download.ModelInstall
import com.example.pocketmusepp.download.Stage
import com.example.pocketmusepp.download.progressText
import com.example.pocketmusepp.download.thumbnailFile
import kotlinx.coroutines.flow.drop

private enum class MarketCategory(@get:StringRes val label: Int) {
    Text(R.string.market_text),
    Image(R.string.market_image),
    Library(R.string.market_library)
}

private val TextStage.isInstallJob: Boolean
    get() = this != TextStage.Checking && this != TextStage.Missing && this != TextStage.Ready

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketScreen(
    viewModel: MarketViewModel,
    authState: AuthState,
    onConnect: () -> Unit,
    onRetryAuth: () -> Unit,
    onDisconnect: () -> Unit,
    onBundledDetails: () -> Unit,
    installs: List<ModelInstall>,
    onInstall: (InstallRequest) -> Unit,
    onCancel: (Long) -> Unit,
    onRetry: (ModelInstall) -> Unit,
    textModels: TextModelState,
    canRemoveText: Boolean,
    onDownloadText: () -> Unit,
    onPauseText: () -> Unit,
    onRemoveText: () -> Unit,
    modifier: Modifier = Modifier,
    restoreThumbnails: suspend () -> Unit = {}
) {
    var category by rememberSaveable { mutableStateOf(MarketCategory.Image) }
    val twoB: @Composable () -> Unit = {
        TextModelRow(textModels, canRemoveText, onDownloadText, onPauseText, onRemoveText)
    }
    val galleryState = rememberLazyGridState()
    val catalog by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun thumbnail(item: ModelInstall): String? {
        if (item.hasThumbnail) return item.thumbnailFile(context).absolutePath
        return item.request.thumbnailUrl ?: catalog.models.firstOrNull {
            it.modelVersionId == item.request.modelVersionId && it.fileId == item.request.fileId
        }?.thumbnailUrl
    }
    val canSubmit = authState is AuthState.Connected || authState is AuthState.Disconnected ||
        authState == AuthState.ReauthenticationRequired || authState == AuthState.Error(AuthOperation.Login)
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    installs.firstOrNull { it.id == detailId }?.let { item ->
        InstallDetailsSheet(item, thumbnail(item), canSubmit || item.sourceHash != null,
            onClose = { detailId = null },
            onCancel = { onCancel(item.id) }, onRetry = { detailId = null; onRetry(item) })
    }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MarketCategory.entries.forEach { tab ->
                val selected = tab == category
                Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 6.dp)
                    .clip(CircleShape)
                    .background(if (selected) SurfaceRaised else Color.Transparent)
                    .selectable(selected, role = Role.Tab, onClick = { category = tab })
                    .padding(horizontal = 8.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(tab.label), style = MaterialTheme.typography.labelLarge,
                        color = if (selected) TextMain else Muted)
                }
            }
        }
        when (category) {
            MarketCategory.Text -> LazyColumn(Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                textModelSection(onBundledDetails, if (textModels.installed) twoB else null)
                if (!textModels.installed) {
                    item {
                        val title = when (textModels.stage) {
                            TextStage.Missing -> "다운로드 가능"
                            TextStage.Checking -> "추가 모델"
                            else -> "설치 작업"
                        }
                        LibraryHeading(title) { SymbolView(Symbol.Download, Accent) }
                    }
                    item(key = TextModel.TwoB.id) { twoB() }
                }
            }
            MarketCategory.Library -> {
                val readyIds = installs.filter { it.stage == Stage.Ready && !it.cleanupPending }.map { it.id }
                LaunchedEffect(readyIds) { if (readyIds.isNotEmpty()) restoreThumbnails() }
                ModelLibrary(installs, onBundledDetails, { detailId = it.id }, textModels.stage,
                    twoB, ::thumbnail, onBrowseImages = { category = MarketCategory.Image })
            }
            MarketCategory.Image -> {
                var selected by rememberSaveable { mutableStateOf<Long?>(null) }
                catalog.models.firstOrNull { it.fileId == selected }?.let { checkpoint ->
                    DownloadSheet(checkpoint, authState, canSubmit,
                        onClose = { selected = null }) {
                        selected = null
                        onInstall(it)
                    }
                }
                LaunchedEffect(viewModel) { viewModel.start() }
                ImageGallery(
                    catalog = catalog,
                    installs = installs,
                    onDetails = { detailId = it.id },
                    onSelect = { selected = it.fileId },
                    gridState = galleryState,
                    onPrefetch = viewModel::prefetch,
                    onLoadMore = viewModel::loadMore,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                ) {
                    CivitaiAccountHeader(authState, onConnect, onRetryAuth, onDisconnect)
                }
            }
        }
    }
}

private fun LazyListScope.textModelSection(onBundledDetails: () -> Unit, twoB: (@Composable () -> Unit)?) {
    item { LibraryHeading("텍스트 모델") { SymbolView(Symbol.Chat, Accent) } }
    item { BundledModelRow(TextModel.Bundled.label, onBundledDetails) { QwenThumbnail() } }
    if (twoB != null) item(key = TextModel.TwoB.id) { twoB() }
}

@Composable
private fun BundledModelRow(name: String, onDetails: () -> Unit, thumbnail: @Composable () -> Unit) {
    ListItem(headlineContent = { Text(name) }, supportingContent = { Text("앱에 포함된 모델") },
        leadingContent = thumbnail, trailingContent = { DefaultModelBadge() },
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onDetails))
}

@Composable
private fun ModelLibrary(installs: List<ModelInstall>, onBundledDetails: () -> Unit, onDetails: (ModelInstall) -> Unit,
    textStage: TextStage, twoB: @Composable () -> Unit, thumbnail: (ModelInstall) -> String?, onBrowseImages: () -> Unit) {
    val (installed, jobs) = installs.partition { it.stage == Stage.Ready }
    var showDreamShaper by rememberSaveable { mutableStateOf(false) }
    if (showDreamShaper) AlertDialog(onDismissRequest = { showDreamShaper = false },
        title = { Text(BundledDreamShaper.NAME) },
        text = { Text("앱에 포함된 SD 1.5 이미지 모델이에요. LCM LoRA가 적용되어 있으며 처음 사용할 때 기기에 약 1.26 GB의 공간이 필요해요.") },
        confirmButton = { TextButton(onClick = { showDreamShaper = false }) { Text("확인") } })
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        textModelSection(onBundledDetails, if (textStage == TextStage.Ready) twoB else null)
        item {
            LibraryHeading("이미지 모델") {
                Icon(painterResource(R.drawable.ic_image), null, Modifier.size(20.dp), tint = Accent)
            }
        }
        item(key = BundledDreamShaper.ID) {
            BundledModelRow(BundledDreamShaper.NAME, { showDreamShaper = true }) {
                Image(painterResource(R.drawable.dreamshaper_cover), contentDescription = null,
                    modifier = modelThumbnailModifier, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            }
        }
        items(installed, key = { it.id }) { item -> LibraryInstallRow(item, thumbnail(item)) { onDetails(item) } }
        if (installed.isEmpty()) item {
            TextButton(onClick = onBrowseImages, modifier = Modifier.fillMaxWidth()) { Text("이미지 모델 둘러보기") }
        }
        if (jobs.isNotEmpty() || textStage.isInstallJob) {
            item { LibraryHeading("설치 작업") { SymbolView(Symbol.Download, Accent) } }
            if (textStage.isInstallJob) item(key = TextModel.TwoB.id) { twoB() }
            items(jobs, key = { it.id }) { item -> LibraryInstallRow(item, thumbnail(item)) { onDetails(item) } }
        }
    }
}

@Composable
private fun LibraryHeading(title: String, icon: @Composable () -> Unit) {
    Row(Modifier.padding(top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        icon()
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun LibraryInstallRow(item: ModelInstall, thumbnail: String?, onDetails: () -> Unit) {
    val context = LocalContext.current
    ListItem(headlineContent = { Text(item.request.modelName) },
        supportingContent = { SourceDescription(ModelSource.Civitai, "${item.request.versionName} · ${item.progressText(context)}") },
        leadingContent = { ModelArtwork(thumbnail, modelThumbnailModifier) },
        trailingContent = { InstallBadge(item) },
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onDetails))
}

@Composable
private fun ImageGallery(
    catalog: MarketState,
    installs: List<ModelInstall>,
    onSelect: (CatalogCheckpoint) -> Unit,
    onDetails: (ModelInstall) -> Unit,
    gridState: LazyGridState,
    onPrefetch: () -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit
) {
    val currentCatalog by rememberUpdatedState(catalog)
    val prefetch by rememberUpdatedState(onPrefetch)
    LaunchedEffect(gridState) {
        // React to scroll position changes. Loading or appending a batch alone should not queue a load.
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .drop(1)
            .collect {
                val lastCard = gridState.layoutInfo.visibleItemsInfo.lastOrNull { item -> item.key is Long }
                if (currentCatalog.status == LoadStatus.Ready && lastCard != null &&
                    lastCard.index - 1 >= currentCatalog.models.size - PREFETCH_CARD_COUNT
                ) {
                    prefetch()
                }
            }
    }

    val cardSpacing = Arrangement.spacedBy(8.dp)
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 12.dp),
        horizontalArrangement = cardSpacing,
        verticalArrangement = cardSpacing
    ) {
        item(key = "civitai-account", span = { GridItemSpan(maxLineSpan) }) { header() }
        items(catalog.models, key = { it.modelId }) { checkpoint ->
            val item = installs.firstOrNull {
                it.request.modelVersionId == checkpoint.modelVersionId && it.request.fileId == checkpoint.fileId
            }
            CheckpointCard(checkpoint, item) {
                if (item == null) onSelect(checkpoint) else onDetails(item)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            CatalogFooter(catalog, onLoadMore)
        }
    }
}

@Composable
private fun CatalogFooter(catalog: MarketState, onLoadMore: () -> Unit) {
    val empty = catalog.models.isEmpty()
    val loading = catalog.status == LoadStatus.Idle || catalog.status == LoadStatus.Loading
    val message = when (catalog.status) {
        LoadStatus.Idle, LoadStatus.Loading ->
            if (catalog.loadedInitialBatch) R.string.market_loading_more else R.string.market_loading
        LoadStatus.Error ->
            if (catalog.loadedInitialBatch) R.string.market_load_more_error else R.string.market_load_error
        LoadStatus.End -> if (empty) R.string.market_empty else R.string.market_end
        LoadStatus.MoreAvailable -> if (empty) R.string.market_empty_so_far else null
        LoadStatus.Ready -> null
    }
    val action = when (catalog.status) {
        LoadStatus.Error -> R.string.market_retry
        LoadStatus.Ready, LoadStatus.MoreAvailable -> R.string.market_load_more
        else -> null
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = if (empty) 24.dp else 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (loading) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        if (message != null) {
            Text(
                text = stringResource(message),
                style = MaterialTheme.typography.bodyMedium,
                color = if (catalog.status == LoadStatus.Error) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (action != null) {
            TextButton(onClick = onLoadMore) { Text(stringResource(action)) }
        }
    }
}

private const val PREFETCH_CARD_COUNT = 4
