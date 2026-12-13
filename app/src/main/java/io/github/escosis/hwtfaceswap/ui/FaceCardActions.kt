package io.github.escosis.hwtfaceswap.ui


import io.github.escosis.hwtfaceswap.Tr
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.escosis.hwtfaceswap.AppActions
import io.github.escosis.hwtfaceswap.AppUiState
import io.github.escosis.hwtfaceswap.FaceItem
import io.github.escosis.hwtfaceswap.R
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 最新值来自页面 owner，而非某个可能尚未重组的 LazyColumn 子项。 */
internal class FaceActionHost(
    val state: () -> AppUiState,
    val actions: () -> AppActions,
    val context: () -> Context,
    val lifecycleOwner: () -> LifecycleOwner,
    val windowInfo: () -> WindowInfo,
    val pickHwt: () -> (() -> Unit),
    val ownerCurrent: () -> Boolean,
)

internal class FaceUiInteraction(
    val modifier: Modifier,
    val context: Context,
    val guard: () -> FaceCardInteractionGuard,
)

// A referential stamp, not a data class: rememberUpdatedState must replace even equal policy frames.
private class FaceUiRenderStamp(val frame: Any)

/** 同一个真实控件的坐标与 owner 同时保护 enabled 回调和 disabled Initial-pass 提示。 */
@Composable
internal fun rememberFaceUiInteraction(
    frame: Any,
    host: FaceActionHost,
    renderedActions: AppActions,
    ownerCurrent: () -> Boolean = { true },
    intentCurrent: () -> Boolean = { true },
): FaceUiInteraction {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    val renderStamp = FaceUiRenderStamp(frame)
    val latestRenderStamp by rememberUpdatedState(renderStamp)
    val owner = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(owner) {
        onDispose {
            owner.set(false)
            coordinates[0] = null
        }
    }
    return FaceUiInteraction(
        modifier = Modifier.onGloballyPositioned { coordinates[0] = it },
        context = context,
        guard = {
            val placed = coordinates[0]
            val attached = placed?.isAttached == true
            val activity = context.faceUiActivity()
            FaceCardInteractionGuard(
                ownerAlive = owner.get() && host.ownerCurrent() && ownerCurrent() &&
                    activity?.isFinishing != true && activity?.isDestroyed != true,
                frameCurrent = latestRenderStamp === renderStamp && latestRenderStamp.frame === frame,
                actionsCurrent = host.actions() === renderedActions,
                contextCurrent = host.context() === context,
                lifecycleOwnerCurrent = host.lifecycleOwner() === lifecycleOwner,
                windowOwnerCurrent = host.windowInfo() === windowInfo,
                resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                windowFocused = windowInfo.isWindowFocused,
                attached = attached,
                visibleBounds = attached && !placed!!.boundsInWindow(clipBounds = true).isEmpty,
                intentCurrent = intentCurrent(),
            )
        },
    )
}

private fun Context.faceUiActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        val base = current.baseContext
        if (base === current) return null
        current = base
    }
    return current as? Activity
}

@Composable
internal fun FacePageActions(
    state: AppUiState,
    actions: AppActions,
    host: FaceActionHost,
    onPickHwt: () -> Unit,
    onGuide: (FacePageGuide) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FacePageActionButton(
                Tr.tr("选择 HWT", "Seleziona HWT", "Select HWT", "Seleccionar HWT", "Choisir un HWT", "Selecionar HWT", "Selecionar HWT", "Избор на HWT", "HWT seç", "HWT auswählen", "Выбрать HWT"), FacePageAction.CHOOSE_HWT,
                state, actions, host, onPickHwt, Modifier.weight(1f),
            )
            // 刷新与清除缓存互换位置；两者仍各占一半，点击条件不变。
            FacePageActionButton(
                if (state.listRefreshing) Tr.tr("正在刷新", "Aggiornamento…", "Refreshing…", "Actualizando…", "Actualisation…", "A atualizar…", "Atualizando…", "Опресняване…", "Yenileniyor…", "Aktualisieren…", "Обновление…") else Tr.tr("刷新列表", "Aggiorna elenco", "Refresh list", "Actualizar lista", "Actualiser la liste", "Atualizar lista", "Atualizar lista", "Опресняване на списъка", "Listeyi yenile", "Liste aktualisieren", "Обновить список"), FacePageAction.REFRESH,
                state, actions, host, onPickHwt, Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))
        FacePageActionButton(
            Tr.tr("清除导入缓存", "Svuota cache di importazione", "Clear import cache", "Borrar caché de importación", "Vider le cache d'importation", "Limpar cache de importação", "Limpar cache de importação", "Изчистване на кеша за импортиране", "İçe aktarma önbelleğini temizle", "Import-Cache leeren", "Очистить кэш импорта"), FacePageAction.CLEAR_IMPORT_CACHE,
            state, actions, host, onPickHwt, Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        // 与「HWT 文件」标题同一字号和字重。
        Text(
            Tr.tr("安装方式", "Metodo di installazione", "Install method", "Método de instalación", "Méthode d'installation", "Método de instalação", "Método de instalação", "Начин на инсталиране", "Yükleme yöntemi", "Installationsart", "Способ установки"),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FacePageActionButton(
                Tr.tr("直接安装", "Installazione diretta", "Direct install", "Instalación directa", "Installation directe", "Instalação direta", "Instalação direta", "Директно инсталиране", "Doğrudan yükleme", "Direktinstallation", "Прямая установка"), FacePageAction.DIRECT_INSTALL,
                state, actions, host, onPickHwt, Modifier.weight(1f),
            )
            FacePageGuideButton(
                Tr.tr("替换安装", "Sostituzione", "Replacement", "Sustitución", "Remplacement", "Substituição", "Substituição", "Замяна", "Değiştirme", "Ersetzen", "Замена"), state, actions, host, onGuide, Modifier.weight(1f),
            )
        }
    }
}

/** 替换入口只做本地引导；目标选择和确认仍走各表盘卡片原有的替换流程。 */
@Composable
private fun FacePageGuideButton(
    text: String,
    state: AppUiState,
    actions: AppActions,
    host: FaceActionHost,
    onGuide: (FacePageGuide) -> Unit,
    modifier: Modifier,
) {
    val hasTargets = state.connected && state.faces.any { it.selectable }
    val reason = when {
        state.introductionPending -> Tr.tr("请先阅读并确认使用说明", "Leggi e conferma prima le istruzioni d'uso", "Read and confirm the usage notes first", "Lee y confirma primero las instrucciones de uso", "Lisez et confirmez d'abord les instructions d'utilisation", "Leia e confirme primeiro as instruções de utilização", "Leia e confirme primeiro as instruções de uso", "Първо прочетете и потвърдете инструкциите за употреба", "Önce kullanım talimatlarını okuyup onaylayın", "Lies und bestätige zuerst die Nutzungshinweise", "Сначала прочитайте и подтвердите инструкцию")
        state.connecting || !state.connected -> Tr.tr("请先前往设备页连接手表", "Vai prima alla pagina Dispositivi e connetti il watch", "Go to the Devices page first and connect the watch", "Ve primero a la página Dispositivos y conecta el reloj", "Allez d'abord sur la page Appareils et connectez la montre", "Vá primeiro à página Dispositivos e ligue o relógio", "Vá primeiro à página Dispositivos e conecte o relógio", "Първо отидете на страницата „Устройства“ и свържете часовника", "Önce Cihazlar sayfasına gidip saati bağlayın", "Geh zuerst zur Seite Geräte und verbinde die Uhr", "Сначала откройте страницу «Устройства» и подключите часы")
        state.quarantine -> Tr.tr("请重新连接后刷新表盘列表", "Riconnettiti e aggiorna l'elenco dei quadranti", "Reconnect and refresh the watch face list", "Vuelve a conectar y actualiza la lista de esferas", "Reconnectez-vous et actualisez la liste des cadrans", "Volte a ligar e atualize a lista de mostradores", "Conecte de novo e atualize a lista de mostradores", "Свържете се отново и опреснете списъка с циферблати", "Yeniden bağlanıp kadran listesini yenileyin", "Verbinde dich neu und aktualisiere die Zifferblattliste", "Переподключитесь и обновите список циферблатов")
        state.listRefreshing -> Tr.tr("正在刷新表盘列表，请稍候", "Aggiornamento dell'elenco dei quadranti, attendi", "Refreshing the watch face list, please wait", "Actualizando la lista de esferas, espera", "Actualisation de la liste des cadrans, patientez", "A atualizar a lista de mostradores, aguarde", "Atualizando a lista de mostradores, aguarde", "Опресняване на списъка с циферблати, изчакайте", "Kadran listesi yenileniyor, bekleyin", "Zifferblattliste wird aktualisiert, bitte warten", "Обновление списка циферблатов, подождите")
        state.source == null -> Tr.tr("请先选择 HWT 文件", "Seleziona prima un file HWT", "Select an HWT file first", "Selecciona primero un archivo HWT", "Sélectionnez d'abord un fichier HWT", "Selecione primeiro um ficheiro HWT", "Selecione primeiro um arquivo HWT", "Първо изберете HWT файл", "Önce bir HWT dosyası seçin", "Wähle zuerst eine HWT-Datei aus", "Сначала выберите файл HWT")
        !state.listReady || !state.listComplete -> Tr.tr("请刷新表盘列表后再替换", "Aggiorna l'elenco dei quadranti prima di sostituire", "Refresh the watch face list before replacing", "Actualiza la lista de esferas antes de sustituir", "Actualisez la liste des cadrans avant de remplacer", "Atualize a lista de mostradores antes de substituir", "Atualize a lista de mostradores antes de substituir", "Опреснете списъка с циферблати преди замяна", "Değiştirmeden önce kadran listesini yenileyin", "Aktualisiere die Zifferblattliste vor dem Ersetzen", "Обновите список циферблатов перед заменой")
        else -> null
    }
    val enabled = reason == null && hasTargets
    val frame = FaceCardGuardFrame.capture(state)
    // 与直接安装一致：未选 HWT 即禁用；其余条件在点击时重新核对同一连接与列表。
    val guardCurrent: () -> Boolean = {
        reason == null && host.state().connected && host.state().source != null &&
            host.state().faces.any { it.selectable }
    }
    // 禁用提示只核对控件归属；若把资格写进 intent，禁用时就永远弹不出原因。
    val interaction = rememberFaceUiInteraction(
        frame, host, actions, intentCurrent = { true },
    )
    ActionButton(
        text = text,
        modifier = modifier.then(interaction.modifier).semantics {
            (reason ?: Tr.tr("当前没有可替换的表盘", "Al momento non ci sono quadranti sostituibili", "No replaceable watch faces right now", "Ahora no hay esferas que se puedan sustituir", "Aucun cadran remplaçable pour le moment", "De momento não há mostradores substituíveis", "No momento não há mostradores substituíveis", "В момента няма циферблати за замяна", "Şu anda değiştirilebilecek kadran yok", "Derzeit keine ersetzbaren Zifferblätter", "Сейчас нет циферблатов для замены").takeIf { !hasTargets })?.let { stateDescription = it }
        },
        enabled = enabled,
        onClick = {
            val latest = host.state()
            val still = FaceCardGuardFrame.capture(latest) == frame && guardCurrent()
            if (still && interaction.guard().allowsInteraction) onGuide(FacePageGuide.REPLACE_SELECT)
        },
        disabledHint = {
            // 提示文案按点击时状态重算，避免用渲染快照里的旧原因误导用户。
            val latest = host.state()
            val latestReason = when {
                latest.introductionPending -> Tr.tr("请先阅读并确认使用说明", "Leggi e conferma prima le istruzioni d'uso", "Read and confirm the usage notes first", "Lee y confirma primero las instrucciones de uso", "Lisez et confirmez d'abord les instructions d'utilisation", "Leia e confirme primeiro as instruções de utilização", "Leia e confirme primeiro as instruções de uso", "Първо прочетете и потвърдете инструкциите за употреба", "Önce kullanım talimatlarını okuyup onaylayın", "Lies und bestätige zuerst die Nutzungshinweise", "Сначала прочитайте и подтвердите инструкцию")
                latest.connecting || !latest.connected -> Tr.tr("请先前往设备页连接手表", "Vai prima alla pagina Dispositivi e connetti il watch", "Go to the Devices page first and connect the watch", "Ve primero a la página Dispositivos y conecta el reloj", "Allez d'abord sur la page Appareils et connectez la montre", "Vá primeiro à página Dispositivos e ligue o relógio", "Vá primeiro à página Dispositivos e conecte o relógio", "Първо отидете на страницата „Устройства“ и свържете часовника", "Önce Cihazlar sayfasına gidip saati bağlayın", "Geh zuerst zur Seite Geräte und verbinde die Uhr", "Сначала откройте страницу «Устройства» и подключите часы")
                latest.quarantine -> Tr.tr("请重新连接后刷新表盘列表", "Riconnettiti e aggiorna l'elenco dei quadranti", "Reconnect and refresh the watch face list", "Vuelve a conectar y actualiza la lista de esferas", "Reconnectez-vous et actualisez la liste des cadrans", "Volte a ligar e atualize a lista de mostradores", "Conecte de novo e atualize a lista de mostradores", "Свържете се отново и опреснете списъка с циферблати", "Yeniden bağlanıp kadran listesini yenileyin", "Verbinde dich neu und aktualisiere die Zifferblattliste", "Переподключитесь и обновите список циферблатов")
                latest.listRefreshing -> Tr.tr("正在刷新表盘列表，请稍候", "Aggiornamento dell'elenco dei quadranti, attendi", "Refreshing the watch face list, please wait", "Actualizando la lista de esferas, espera", "Actualisation de la liste des cadrans, patientez", "A atualizar a lista de mostradores, aguarde", "Atualizando a lista de mostradores, aguarde", "Опресняване на списъка с циферблати, изчакайте", "Kadran listesi yenileniyor, bekleyin", "Zifferblattliste wird aktualisiert, bitte warten", "Обновление списка циферблатов, подождите")
                latest.source == null -> Tr.tr("请先选择 HWT 文件", "Seleziona prima un file HWT", "Select an HWT file first", "Selecciona primero un archivo HWT", "Sélectionnez d'abord un fichier HWT", "Selecione primeiro um ficheiro HWT", "Selecione primeiro um arquivo HWT", "Първо изберете HWT файл", "Önce bir HWT dosyası seçin", "Wähle zuerst eine HWT-Datei aus", "Сначала выберите файл HWT")
                !latest.listReady || !latest.listComplete -> Tr.tr("请刷新表盘列表后再替换", "Aggiorna l'elenco dei quadranti prima di sostituire", "Refresh the watch face list before replacing", "Actualiza la lista de esferas antes de sustituir", "Actualisez la liste des cadrans avant de remplacer", "Atualize a lista de mostradores antes de substituir", "Atualize a lista de mostradores antes de substituir", "Опреснете списъка с циферблати преди замяна", "Değiştirmeden önce kadran listesini yenileyin", "Aktualisiere die Zifferblattliste vor dem Ersetzen", "Обновите список циферблатов перед заменой")
                latest.faces.none { it.selectable } -> Tr.tr("当前没有可替换的表盘", "Al momento non ci sono quadranti sostituibili", "No replaceable watch faces right now", "Ahora no hay esferas que se puedan sustituir", "Aucun cadran remplaçable pour le moment", "De momento não há mostradores substituíveis", "No momento não há mostradores substituíveis", "В момента няма циферблати за замяна", "Şu anda değiştirilebilecek kadran yok", "Derzeit keine ersetzbaren Zifferblätter", "Сейчас нет циферблатов для замены")
                else -> reason
            }
            if (latestReason != null && interaction.guard().allowsInteraction)
                Toast.makeText(interaction.context, latestReason, Toast.LENGTH_SHORT).show()
        },
    )
}

@Composable
private fun FacePageActionButton(
    text: String,
    action: FacePageAction,
    state: AppUiState,
    actions: AppActions,
    host: FaceActionHost,
    onPickHwt: () -> Unit,
    modifier: Modifier,
) {
    val frame = FaceCardPolicy.capturePageAction(state, action)
    val interaction = rememberFaceUiInteraction(
        frame, host, actions,
        intentCurrent = { action != FacePageAction.CHOOSE_HWT || host.pickHwt() === onPickHwt },
    )
    ActionButton(
        text = text,
        modifier = modifier.then(interaction.modifier).semantics {
            frame.disabledReason?.let { stateDescription = it.message }
        },
        enabled = frame.enabled,
        onClick = {
            FaceCardPolicy.invokePageEnabled(frame, host.state(), actions, host.actions(), interaction.guard(), onPickHwt)
        },
        disabledHint = {
            FaceCardPolicy.invokePageDisabledHint(frame, host.state(), actions, host.actions(), interaction.guard()) { message ->
                Toast.makeText(interaction.context, message, Toast.LENGTH_SHORT).show()
            }
        },
    )
}

/** 三枚同权重胶囊始终存在；真实 Button 的 enabled / 无障碍 disabled 语义不被提示层放宽。 */
@Composable
internal fun FaceCardActions(
    face: FaceItem,
    epoch: Long,
    state: AppUiState,
    actions: AppActions,
    host: FaceActionHost,
    ownerCurrent: () -> Boolean,
    expandedIntentCurrent: () -> Boolean,
) {
    val iconAlpha = faceCardIconAlpha(state.theme, isSystemInDarkTheme())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (action in FaceCardAction.entries) {
            FaceActionCapsule(
                FaceCardPolicy.capture(state, face, epoch, action), actions, host,
                ownerCurrent, expandedIntentCurrent, iconAlpha, Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun FaceActionCapsule(
    frame: FaceCardActionFrame,
    actions: AppActions,
    host: FaceActionHost,
    ownerCurrent: () -> Boolean,
    expandedIntentCurrent: () -> Boolean,
    iconAlpha: Float,
    modifier: Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    val container = scheme.secondaryContainer.copy(alpha = 0.8f)
    val iconTint = scheme.onSurface.copy(alpha = iconAlpha)
    val interaction = rememberFaceUiInteraction(frame, host, actions, ownerCurrent, expandedIntentCurrent)
    val disabledHint: () -> Unit = {
        FaceCardPolicy.invokeDisabledHint(frame, host.state(), actions, host.actions(), interaction.guard()) { message ->
            Toast.makeText(interaction.context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val hintModifier = if (!frame.enabled) {
        disabledButtonHintModifier(disabledHint, DisabledButtonHintShape.CAPSULE)
    } else Modifier
    val icon = ImageVector.vectorResource(when (frame.action) {
        FaceCardAction.REPLACE -> R.drawable.ic_round_autorenew
        FaceCardAction.ENABLE -> R.drawable.ic_round_check_circle_outline
        FaceCardAction.DELETE -> R.drawable.ic_clean
    })
    Button(
        onClick = {
            FaceCardPolicy.invokeEnabled(frame, host.state(), actions, host.actions(), interaction.guard())
        },
        modifier = modifier
            .then(interaction.modifier)
            .alpha(if (frame.enabled) 1f else 0.38f)
            .clip(CircleShape)
            .background(container)
            .then(hintModifier)
            .semantics { frame.disabledReason?.let { stateDescription = it.message } },
        enabled = frame.enabled,
        // Public 0.9.3 Button supplies behavior/semantics; the outer CircleShape is the exact capsule.
        // A transparent, square inner surface cannot shrink that silhouette into a squircle.
        cornerRadius = 0.dp,
        minHeight = 35.dp,
        minWidth = 35.dp,
        colors = ButtonDefaults.buttonColors(
            color = Color.Transparent, disabledColor = Color.Transparent,
            contentColor = iconTint, disabledContentColor = iconTint,
        ),
        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = iconTint)
        Spacer(Modifier.width(4.dp))
        Text(
            frame.action.label, color = iconTint,
            fontWeight = FontWeight.Medium, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
