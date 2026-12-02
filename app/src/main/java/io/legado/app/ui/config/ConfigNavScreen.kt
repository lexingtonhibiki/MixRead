package io.legado.app.ui.config

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.feature.mixread.MixReadIntent
import io.legado.app.feature.mixread.MixReadOverlays
import io.legado.app.feature.mixread.MixReadEffect
import io.legado.app.platform.mixread.MixReadSpeech
import io.legado.app.platform.mixread.MixReadSpeechFailure
import io.legado.app.feature.mixread.MixReadViewModel
import io.legado.app.ui.config.otherConfig.OtherConfigIntent
import io.legado.app.ui.config.otherConfig.OtherConfigViewModel
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.SplicedColumnGroup
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.DropdownListSettingItem
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigNavScreen(
    onBackClick: () -> Unit,
    onNavigateToOther: () -> Unit,
    onNavigateToRead: () -> Unit,
    onNavigateToReadAloud: () -> Unit,
    onNavigateToCover: () -> Unit,
    onNavigateToTheme: () -> Unit,
    onNavigateToBackup: () -> Unit,
    onNavigateToAi: () -> Unit,
    onNavigateToDownloadCache: () -> Unit,
    onNavigateToTranslation: () -> Unit,
    onNavigateToLab: () -> Unit,
    onNavigateToPrivate: () -> Unit,
    languageViewModel: OtherConfigViewModel = koinViewModel(),
    mixReadViewModel: MixReadViewModel = koinViewModel(),
) {
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    val language = languageViewModel.uiState.collectAsStateWithLifecycle().value.language
    val mixReadState = mixReadViewModel.uiState.collectAsStateWithLifecycle().value

    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.setting),
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    TopBarNavigationButton(onClick = onBackClick)
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = adaptiveContentPadding(
                top = paddingValues.calculateTopPadding(),
                bottom = 120.dp
            )
        ) {
            item {
                SplicedColumnGroup {
                    DropdownListSettingItem(
                        title = stringResource(R.string.language),
                        selectedValue = language,
                        displayEntries = stringArrayResource(R.array.mixread_language_choices),
                        entryValues = stringArrayResource(R.array.language_value),
                        onValueChange = {
                            languageViewModel.onIntent(OtherConfigIntent.LanguageChanged(it))
                        },
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.theme_setting),
                        onClick = onNavigateToTheme
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.other_setting),
                        onClick = onNavigateToOther
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.read_config),
                        onClick = onNavigateToRead
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.mixread_menu),
                        onClick = { mixReadViewModel.onIntent(MixReadIntent.OpenSettings) }
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.aloud_config),
                        description = stringResource(R.string.multi_role_rule_summary),
                        onClick = onNavigateToReadAloud
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.cover_config),
                        onClick = onNavigateToCover
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.download_cache_config),
                        onClick = onNavigateToDownloadCache
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.backup_restore),
                        onClick = onNavigateToBackup
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.ai_config),
                        onClick = onNavigateToAi
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.translation_config),
                        onClick = onNavigateToTranslation
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.privacy),
                        onClick = onNavigateToPrivate
                    )
                    ClickableSettingItem(
                        title = stringResource(R.string.lab_setting),
                        onClick = onNavigateToLab
                    )
                }
            }
        }
    }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val speech = remember(context) { MixReadSpeech(context) }
    DisposableEffect(lifecycleOwner, speech) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) speech.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            speech.close()
        }
    }
    LaunchedEffect(mixReadViewModel, lifecycleOwner, speech) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            mixReadViewModel.effects.collect { effect ->
                when (effect) {
                    is MixReadEffect.Speak -> speech.speak(effect.english) { failure ->
                        when (failure) {
                            MixReadSpeechFailure.EnglishOfflineVoiceUnavailable,
                            MixReadSpeechFailure.EngineUnavailable -> mixReadViewModel.onIntent(MixReadIntent.SpeechFailed(true))
                            MixReadSpeechFailure.EmptyWord, MixReadSpeechFailure.SpeakRejected,
                            MixReadSpeechFailure.SpeakFailed -> mixReadViewModel.onIntent(MixReadIntent.SpeechFailed(false))
                            else -> Unit
                        }
                    }
                    MixReadEffect.StopSpeech -> speech.stop()
                }
            }
        }
    }
    MixReadOverlays(mixReadState, mixReadViewModel::onIntent)
}
