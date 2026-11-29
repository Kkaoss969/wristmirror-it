package io.github.escosis.hwtfaceswap

import java.util.WeakHashMap

/** 本地说明标记；按软件安装版本确认，不含 MAC、账户或厂商协议接受状态。 */
internal class IntroductionReadMarker(
    private val preferenceOwner: Any,
    private val readAcknowledged: () -> Boolean,
    private val commitAcknowledged: () -> Boolean,
) {
    fun isAcknowledged(): Boolean = synchronized(uncommittedOwners) {
        !uncommittedOwners.containsKey(preferenceOwner) && runCatching(readAcknowledged).getOrDefault(false)
    }

    fun acknowledge(): Boolean = synchronized(uncommittedOwners) {
        // SharedPreferences.commit(false/throw) 可能已更新内存，不能把该值当作可靠保存。
        // 同进程新 VM 仍需显示并重试；重试必须真的 commit，不能仅重读内存后跳过写入。
        val committed = runCatching(commitAcknowledged).getOrDefault(false)
        if (committed) uncommittedOwners.remove(preferenceOwner)
        else uncommittedOwners[preferenceOwner] = Unit
        committed
    }

    companion object {
        const val KEY = "introduction_acknowledged"
        const val INSTALLATION_KEY = "introduction_acknowledged_installation"
        fun isCurrentInstallation(acknowledged: String?, current: String): Boolean =
            acknowledged != null && acknowledged == current
        private val uncommittedOwners = WeakHashMap<Any, Unit>()
    }
}

/** 说明未读不消费机会；确认后仍保持原有“首次尝试即消费，包括设置关闭/无设备”的规则。 */
internal class StartupConnectionOpportunity {
    private var taken = false

    fun take(introductionPending: Boolean, eligible: Boolean): Boolean {
        if (introductionPending || taken) return false
        taken = true
        return eligible
    }
}

/** 只在本 Activity 的真实说明退出后登记；暂停可等待 RESUMED，不向其他 Activity/owner 转移。 */
internal class IntroductionStartupCompletion(private val owner: Any) {
    // 只记本地代次/目标，不携带明文 ID；暂停期间换连接/设备/清理后不能借旧说明启动。
    private data class Receipt(val epoch: Long, val revision: Long, val address: String?, val unpairToken: Long) {
        fun isCurrent(state: AppUiState): Boolean = epoch == state.connectionEpoch && revision == state.connectionFormRevision &&
            address == state.selectedDeviceAddress && unpairToken == state.unpairToken
    }
    private var pending: Receipt? = null
    private var consumed = false

    fun recordRetired(callbackOwner: Any, acknowledged: Boolean, current: AppUiState): Boolean {
        if (callbackOwner !== owner || !acknowledged || current.introductionPending || consumed || pending != null) return false
        pending = Receipt(current.connectionEpoch, current.connectionFormRevision, current.selectedDeviceAddress, current.unpairToken)
        return true
    }

    fun take(currentOwner: Any, resumed: Boolean, current: AppUiState): Boolean {
        val receipt = pending ?: return false
        if (currentOwner !== owner || consumed || !resumed) return false
        if (!receipt.isCurrent(current)) { pending = null; consumed = true; return false }
        if (current.introductionPending || !UiPolicy.introductionModalAvailable(current)) return false
        pending = null
        consumed = true
        return true
    }
}

/** 只保护当前说明 owner 的 UI 回调；真实 VM/Activity 另核对最新运行时和连接代次。 */
internal object IntroductionPolicy {
    fun retainWindow(introductionPending: Boolean, acknowledgingHere: Boolean, acknowledgedHere: Boolean, finished: Boolean): Boolean =
        !finished && (introductionPending || acknowledgingHere || acknowledgedHere)

    fun canInteract(ownerAlive: Boolean, ownerVisible: Boolean, current: AppUiState): Boolean =
        ownerAlive && ownerVisible && UiPolicy.showIntroduction(current)

    fun canRetireDismissal(ownerAlive: Boolean, acknowledgedHere: Boolean, finished: Boolean): Boolean =
        ownerAlive && acknowledgedHere && !finished

    fun canFinishDismissal(ownerAlive: Boolean, acknowledgedHere: Boolean, finished: Boolean, current: AppUiState): Boolean =
        canRetireDismissal(ownerAlive, acknowledgedHere, finished) && !current.introductionPending && UiPolicy.introductionModalAvailable(current)

    fun canCompleteAfterDisposal(ownerAlive: Boolean, acknowledgedHere: Boolean, finished: Boolean,
        libraryFinished: Boolean, nativeDisposed: Boolean, current: AppUiState): Boolean =
        libraryFinished && nativeDisposed && canFinishDismissal(ownerAlive, acknowledgedHere, finished, current)
}

internal data class IntroductionTextPart(val text: String, val url: String? = null, val bold: Boolean = false)
internal data class IntroductionListItem(val parts: List<IntroductionTextPart>) {
    val text: String get() = parts.joinToString("") { it.text }
}
internal data class IntroductionSection(val title: String, val items: List<IntroductionListItem>)

/** 内置使用说明；仅使用三级标题和列表，不依赖完整 Markdown 渲染。 */
internal object IntroductionContent {
    // 保留供现有说明弹窗中的复制 helper 编译使用；当前说明不生成链接片段。
    const val VMALL_URL = "https://www.vmall.com"
    val markdown = Tr.tr("""
        ### 项目说明
        - 腕镜是一款用于管理华为手表表盘和安装第三方 HWT 表盘的 Android 应用，提供**直接安装**和**替换已有表盘**两种方式（其中替换法支持直装法失灵的新鸿蒙版本），支持采用兼容表盘协议的 WATCH、GT、FIT、BAND 等设备。
        - 该版本（1.2.1）改善了部分华为手表的连接与表盘列表兼容性。可识别的长编号表盘现在也能从原有的「启用」入口切换。
        ### 使用建议
        - 使用前请先**退出运动健康并清理其后台**，避免同时占用连接通道导致操作失败。
        - 建议使用内置功能**获取华为 ID**。填写错误可能导致手表询问是否清空数据，遇到此提示请勿确认，应取消并核对配置。
        - 替换会**覆盖原表盘**，请先从运动健康下载免费表盘（建议从“官方免费表盘”中下载而非“表盘市场”中），或选择不再使用的表盘作为目标。原表盘可重新从运动健康中下载恢复。
        - WATCH 系列全能模式使用 XML 或兼容格式直装，不支持替换；WATCH 省电模式以及 GT、FIT 等系列使用 BIN 资源，直装适用于固件 6.0.0.32 之前，较新固件可尝试替换。
        - WATCH 系列切换模式后，若无法连接，可先断开连接，再使用**重新协议绑定**。
    """, """
        ### Descrizione del progetto
        - WristMirror è un'app Android per gestire i quadranti degli smartwatch Huawei e installare quadranti HWT di terze parti, con due metodi: **installazione diretta** e **sostituzione di un quadrante esistente** (la sostituzione funziona anche sulle versioni HarmonyOS più recenti, dove l'installazione diretta non va). Supporta i dispositivi WATCH, GT, FIT, BAND ecc. che usano il protocollo quadranti compatibile. Autore: Escosis (github.com/Escosis/WristMirror, licenza Apache-2.0). Questa è una traduzione non ufficiale, distribuita da Kkaoss969 con Gateway Assistant.
        - Questa versione (1.2.1) migliora la compatibilità di connessione ed elenco dei quadranti con alcuni watch Huawei. I quadranti con ID lungo riconosciuti ora si possono attivare anche dal solito pulsante «Attiva».
        ### Consigli d'uso
        - Primo collegamento: 1) togli l'abbinamento dello smartwatch dal menu Bluetooth del telefono; 2) trova il tuo ID Huawei con l'apposita funzione dell'app; 3) abbina lo smartwatch dall'app, inserendo il tuo ID Huawei.
        - ⚠️ Importante: senza ID Huawei (o con uno sbagliato) lo smartwatch viene riportato alle impostazioni di fabbrica. Se lo smartwatch chiede di cancellare i dati, non confermare.
        - Prima dell'uso **chiudi Huawei Health e rimuovila anche dalle app in background**, per evitare che occupi il canale di connessione e faccia fallire le operazioni.
        - Si consiglia di **ottenere l'ID Huawei** con la funzione integrata. Un ID errato può far chiedere al watch se cancellare i dati: in quel caso non confermare, annulla e controlla la configurazione.
        - La sostituzione **sovrascrive il quadrante originale**: scarica prima un quadrante gratuito da Huawei Health (meglio dalla sezione dei quadranti gratuiti ufficiali che dal negozio quadranti), oppure scegli come destinazione un quadrante che non usi più. Il quadrante originale si può ripristinare riscaricandolo da Huawei Health.
        - I WATCH in modalità completa usano l'installazione diretta con formato XML o compatibile e non supportano la sostituzione; i WATCH in modalità risparmio energetico e le serie GT, FIT ecc. usano risorse BIN: l'installazione diretta funziona con firmware precedenti alla 6.0.0.32, con firmware più recenti si può provare la sostituzione.
        - Se dopo aver cambiato modalità un WATCH non si connette, disconnettiti e poi usa **Riassocia protocollo**.
    """, """
        ### About the project
        - WristMirror is an Android app to manage Huawei watch faces and install third-party HWT watch faces, with two methods: **direct install** and **replacing an existing watch face** (replacement also works on newer HarmonyOS versions where direct install fails). It supports WATCH, GT, FIT, BAND etc. devices using the compatible watch face protocol. Author: Escosis (github.com/Escosis/WristMirror, Apache-2.0 license). This is an unofficial translation, distributed by Kkaoss969 with Gateway Assistant.
        - This version (1.2.1) improves connection and watch face list compatibility with some Huawei watches. Recognized long-ID watch faces can now also be switched to from the usual «Enable» button.
        ### Usage tips
        - First connection: 1) unpair the smartwatch from the phone's Bluetooth menu; 2) find your Huawei ID with the app's dedicated feature; 3) pair the smartwatch from the app, entering your Huawei ID.
        - ⚠️ Important: without a Huawei ID (or with a wrong one) the smartwatch is reset to factory settings. If the smartwatch asks to erase its data, don't confirm.
        - Before use, **close Huawei Health and remove it from recent apps**, so it doesn't hold the connection channel and make operations fail.
        - **Get the Huawei ID** with the built-in feature. A wrong ID may make the watch ask whether to erase its data: if that happens don't confirm, cancel and check the configuration.
        - Replacement **overwrites the original watch face**: first download a free watch face from Huawei Health (better from the official free watch faces than from the watch face store), or pick one you no longer use as the target. You can restore the original by downloading it again from Huawei Health.
        - WATCH series in full mode use direct install with the XML or compatible format and don't support replacement; WATCH in power-saving mode and GT, FIT etc. series use BIN resources: direct install works with firmware older than 6.0.0.32, on newer firmware try replacement.
        - If a WATCH won't connect after switching mode, disconnect first, then use **Re-bind protocol**.
    """, """
        ### Sobre el proyecto
        - WristMirror es una app Android para gestionar esferas de relojes Huawei e instalar esferas HWT de terceros, con dos métodos: **instalación directa** y **sustitución de una esfera existente** (la sustitución funciona también en las versiones recientes de HarmonyOS donde la instalación directa falla). Es compatible con dispositivos WATCH, GT, FIT, BAND, etc. con el protocolo de esferas compatible. Autor: Escosis (github.com/Escosis/WristMirror, licencia Apache-2.0). Esta es una traducción no oficial, distribuida por Kkaoss969 con Gateway Assistant.
        - Esta versión (1.2.1) mejora la compatibilidad de conexión y de la lista de esferas con algunos relojes Huawei. Las esferas con ID largo reconocidas ahora también se pueden activar desde el botón «Activar» de siempre.
        ### Consejos de uso
        - Primera conexión: 1) desempareja el reloj desde el menú Bluetooth del teléfono; 2) busca tu ID de Huawei con la función de la app; 3) empareja el reloj desde la app, introduciendo tu ID de Huawei.
        - ⚠️ Importante: sin ID de Huawei (o con uno incorrecto) el reloj se restablece a los ajustes de fábrica. Si el reloj pide borrar sus datos, no confirmes.
        - Antes de usarla, **cierra Huawei Health y quítala de las apps recientes**, para que no ocupe el canal de conexión y haga fallar las operaciones.
        - **Obtén el ID de Huawei** con la función integrada. Un ID incorrecto puede hacer que el reloj pregunte si borrar sus datos: en ese caso no confirmes, cancela y revisa la configuración.
        - La sustitución **sobrescribe la esfera original**: descarga primero una esfera gratuita desde Huawei Health (mejor de las esferas gratuitas oficiales que de la tienda de esferas), o elige como destino una que ya no uses. Puedes recuperar la original volviendo a descargarla desde Huawei Health.
        - Los WATCH en modo completo usan la instalación directa con formato XML o compatible y no admiten la sustitución; los WATCH en modo de ahorro de energía y las series GT, FIT, etc. usan recursos BIN: la instalación directa funciona con firmware anterior a 6.0.0.32, con firmware más reciente prueba la sustitución.
        - Si tras cambiar de modo un WATCH no se conecta, desconéctate primero y luego usa **Volver a vincular protocolo**.
    """, """
        ### À propos du projet
        - WristMirror est une app Android pour gérer les cadrans des montres Huawei et installer des cadrans HWT tiers, avec deux méthodes : **installation directe** et **remplacement d'un cadran existant** (le remplacement fonctionne aussi sur les versions récentes de HarmonyOS où l'installation directe échoue). Elle prend en charge les appareils WATCH, GT, FIT, BAND, etc. utilisant le protocole de cadrans compatible. Auteur : Escosis (github.com/Escosis/WristMirror, licence Apache-2.0). Ceci est une traduction non officielle, distribuée par Kkaoss969 avec Gateway Assistant.
        - Cette version (1.2.1) améliore la compatibilité de la connexion et de la liste des cadrans avec certaines montres Huawei. Les cadrans à ID long reconnus peuvent maintenant aussi être activés depuis le bouton «Activer» habituel.
        ### Conseils d'utilisation
        - Première connexion : 1) dissociez la montre depuis le menu Bluetooth du téléphone ; 2) trouvez votre ID Huawei avec la fonction prévue dans l'app ; 3) associez la montre depuis l'app en saisissant votre ID Huawei.
        - ⚠️ Important : sans ID Huawei (ou avec un ID erroné), la montre est réinitialisée aux paramètres d'usine. Si la montre demande d'effacer ses données, ne confirmez pas.
        - Avant l'utilisation, **fermez Huawei Health et retirez-la des apps récentes**, pour qu'elle n'occupe pas le canal de connexion et ne fasse pas échouer les opérations.
        - **Obtenez l'ID Huawei** avec la fonction intégrée. Un ID erroné peut amener la montre à demander d'effacer ses données : dans ce cas ne confirmez pas, annulez et vérifiez la configuration.
        - Le remplacement **écrase le cadran d'origine** : téléchargez d'abord un cadran gratuit depuis Huawei Health (plutôt parmi les cadrans gratuits officiels que dans la boutique de cadrans), ou choisissez comme cible un cadran que vous n'utilisez plus. Vous pouvez restaurer l'original en le retéléchargeant depuis Huawei Health.
        - Les WATCH en mode complet utilisent l'installation directe au format XML ou compatible et ne prennent pas en charge le remplacement ; les WATCH en mode économie d'énergie et les séries GT, FIT, etc. utilisent des ressources BIN : l'installation directe fonctionne avec un firmware antérieur à 6.0.0.32, avec un firmware plus récent essayez le remplacement.
        - Si une WATCH ne se connecte plus après un changement de mode, déconnectez-vous d'abord, puis utilisez **Réassocier le protocole**.
    """, """
        ### Sobre o projeto
        - O WristMirror é uma app Android para gerir mostradores de relógios Huawei e instalar mostradores HWT de terceiros, com dois métodos: **instalação direta** e **substituição de um mostrador existente** (a substituição funciona também nas versões recentes do HarmonyOS em que a instalação direta falha). Suporta dispositivos WATCH, GT, FIT, BAND, etc. com o protocolo de mostradores compatível. Autor: Escosis (github.com/Escosis/WristMirror, licença Apache-2.0). Esta é uma tradução não oficial, distribuída por Kkaoss969 com o Gateway Assistant.
        - Esta versão (1.2.1) melhora a compatibilidade da ligação e da lista de mostradores com alguns relógios Huawei. Os mostradores com ID longo reconhecidos podem agora também ser ativados a partir do botão «Ativar» habitual.
        ### Conselhos de utilização
        - Primeira ligação: 1) desemparelhe o relógio no menu Bluetooth do telemóvel; 2) encontre o seu ID Huawei com a função da app; 3) emparelhe o relógio a partir da app, introduzindo o seu ID Huawei.
        - ⚠️ Importante: sem ID Huawei (ou com um errado) o relógio é reposto nas definições de fábrica. Se o relógio pedir para apagar os dados, não confirme.
        - Antes de usar, **feche a Huawei Health e remova-a das apps recentes**, para não ocupar o canal de ligação e fazer falhar as operações.
        - **Obtenha o ID Huawei** com a função integrada. Um ID errado pode fazer o relógio perguntar se quer apagar os dados: nesse caso não confirme, cancele e verifique a configuração.
        - A substituição **sobrescreve o mostrador original**: transfira primeiro um mostrador gratuito da Huawei Health (de preferência dos mostradores gratuitos oficiais e não da loja de mostradores), ou escolha como destino um que já não use. Pode recuperar o original transferindo-o de novo da Huawei Health.
        - Os WATCH em modo completo usam a instalação direta com formato XML ou compatível e não suportam a substituição; os WATCH em modo de poupança de energia e as séries GT, FIT, etc. usam recursos BIN: a instalação direta funciona com firmware anterior a 6.0.0.32, com firmware mais recente experimente a substituição.
        - Se depois de mudar de modo um WATCH não se ligar, desligue primeiro e depois use **Voltar a associar protocolo**.
    """, """
        ### Sobre o projeto
        - O WristMirror é um app Android para gerenciar mostradores de relógios Huawei e instalar mostradores HWT de terceiros, com dois métodos: **instalação direta** e **substituição de um mostrador existente** (a substituição funciona também nas versões recentes do HarmonyOS em que a instalação direta falha). É compatível com dispositivos WATCH, GT, FIT, BAND etc. com o protocolo de mostradores compatível. Autor: Escosis (github.com/Escosis/WristMirror, licença Apache-2.0). Esta é uma tradução não oficial, distribuída por Kkaoss969 com o Gateway Assistant.
        - Esta versão (1.2.1) melhora a compatibilidade da conexão e da lista de mostradores com alguns relógios Huawei. Os mostradores com ID longo reconhecidos agora também podem ser ativados pelo botão «Ativar» de sempre.
        ### Dicas de uso
        - Primeira conexão: 1) desfaça o pareamento do relógio no menu Bluetooth do celular; 2) encontre seu ID Huawei com a função do app; 3) pareie o relógio pelo app, inserindo seu ID Huawei.
        - ⚠️ Importante: sem ID Huawei (ou com um errado) o relógio volta às configurações de fábrica. Se o relógio pedir para apagar os dados, não confirme.
        - Antes de usar, **feche o Huawei Health e remova-o dos apps recentes**, para ele não ocupar o canal de conexão e fazer as operações falharem.
        - **Obtenha o ID Huawei** com a função integrada. Um ID errado pode fazer o relógio perguntar se quer apagar os dados: nesse caso não confirme, cancele e verifique a configuração.
        - A substituição **sobrescreve o mostrador original**: baixe primeiro um mostrador gratuito pelo Huawei Health (de preferência dos mostradores gratuitos oficiais, não da loja de mostradores), ou escolha como destino um que você não usa mais. Você pode recuperar o original baixando-o de novo pelo Huawei Health.
        - Os WATCH no modo completo usam a instalação direta com formato XML ou compatível e não suportam a substituição; os WATCH no modo de economia de energia e as séries GT, FIT etc. usam recursos BIN: a instalação direta funciona com firmware anterior a 6.0.0.32, com firmware mais recente tente a substituição.
        - Se depois de mudar de modo um WATCH não conectar, desconecte primeiro e depois use **Vincular protocolo de novo**.
    """, """
        ### За проекта
        - WristMirror е приложение за Android за управление на циферблати на часовници Huawei и инсталиране на HWT циферблати от трети страни, с два метода: **директно инсталиране** и **замяна на съществуващ циферблат** (замяната работи и на по-новите версии на HarmonyOS, където директното инсталиране не работи). Поддържа устройства WATCH, GT, FIT, BAND и др. със съвместимия протокол за циферблати. Автор: Escosis (github.com/Escosis/WristMirror, лиценз Apache-2.0). Това е неофициален превод, разпространяван от Kkaoss969 с Gateway Assistant.
        - Тази версия (1.2.1) подобрява съвместимостта на връзката и на списъка с циферблати при някои часовници Huawei. Разпознатите циферблати с дълъг ID вече могат да се активират и от обичайния бутон „Активиране“.
        ### Съвети за употреба
        - Първо свързване: 1) разкачете часовника от менюто Bluetooth на телефона; 2) намерете своя Huawei ID с функцията на приложението; 3) сдвоете часовника от приложението, като въведете своя Huawei ID.
        - ⚠️ Важно: без Huawei ID (или с грешен) часовникът се връща към фабричните настройки. Ако часовникът поиска да изтрие данните си, не потвърждавайте.
        - Преди употреба **затворете Huawei Health и я махнете от последните приложения**, за да не заема канала за връзка и да не проваля операциите.
        - **Вземете Huawei ID** с вградената функция. Грешен ID може да накара часовника да попита дали да изтрие данните си: тогава не потвърждавайте, отменете и проверете настройките.
        - Замяната **презаписва оригиналния циферблат**: първо изтеглете безплатен циферблат от Huawei Health (по-добре от официалните безплатни циферблати, отколкото от магазина за циферблати) или изберете за цел такъв, който вече не използвате. Оригиналът може да се възстанови, като го изтеглите отново от Huawei Health.
        - WATCH в пълен режим използват директно инсталиране с формат XML или съвместим формат и не поддържат замяна; WATCH в енергоспестяващ режим и сериите GT, FIT и др. използват ресурси BIN: директното инсталиране работи с фърмуер по-стар от 6.0.0.32, при по-нов фърмуер опитайте замяна.
        - Ако след смяна на режима WATCH не се свързва, първо прекъснете връзката, после използвайте **Ново обвързване на протокола**.
    """, """
        ### Proje hakkında
        - WristMirror, Huawei saat kadranlarını yönetmek ve üçüncü taraf HWT kadranları yüklemek için bir Android uygulamasıdır; iki yöntem sunar: **doğrudan yükleme** ve **mevcut bir kadranı değiştirme** (değiştirme, doğrudan yüklemenin çalışmadığı yeni HarmonyOS sürümlerinde de çalışır). Uyumlu kadran protokolünü kullanan WATCH, GT, FIT, BAND vb. cihazları destekler. Geliştirici: Escosis (github.com/Escosis/WristMirror, Apache-2.0 lisansı). Bu, Kkaoss969 tarafından Gateway Assistant ile dağıtılan resmî olmayan bir çeviridir.
        - Bu sürüm (1.2.1) bazı Huawei saatlerde bağlantı ve kadran listesi uyumluluğunu iyileştirir. Tanınan uzun kimlikli kadranlara artık her zamanki «Etkinleştir» düğmesinden de geçilebilir.
        ### Kullanım önerileri
        - İlk bağlantı: 1) saatin eşleştirmesini telefonun Bluetooth menüsünden kaldırın; 2) Huawei ID'nizi uygulamadaki özellikle bulun; 3) Huawei ID'nizi girerek saati uygulamadan eşleştirin.
        - ⚠️ Önemli: Huawei ID olmadan (veya yanlış bir ID ile) saat fabrika ayarlarına sıfırlanır. Saat verilerini silmeyi sorarsa onaylamayın.
        - Kullanmadan önce **Huawei Health'i kapatın ve son uygulamalardan kaldırın**; böylece bağlantı kanalını meşgul edip işlemlerin başarısız olmasına yol açmaz.
        - **Huawei ID'yi** yerleşik özellikle **alın**. Yanlış bir ID, saatin verilerini silmeyi sormasına yol açabilir: bu durumda onaylamayın, iptal edip yapılandırmayı kontrol edin.
        - Değiştirme **orijinal kadranın üzerine yazar**: önce Huawei Health'ten ücretsiz bir kadran indirin (kadran mağazası yerine resmî ücretsiz kadranlardan) veya artık kullanmadığınız bir kadranı hedef olarak seçin. Orijinal kadranı Huawei Health'ten yeniden indirerek geri yükleyebilirsiniz.
        - Tam moddaki WATCH serisi XML veya uyumlu biçimle doğrudan yükleme kullanır ve değiştirmeyi desteklemez; güç tasarrufu modundaki WATCH ile GT, FIT vb. seriler BIN kaynakları kullanır: doğrudan yükleme 6.0.0.32'den eski yazılımlarda çalışır, daha yeni yazılımlarda değiştirmeyi deneyin.
        - Mod değiştirdikten sonra bir WATCH bağlanmıyorsa önce bağlantıyı kesin, sonra **Protokolü yeniden bağla**yı kullanın.
    """, """
        ### Über das Projekt
        - WristMirror ist eine Android-App zum Verwalten von Huawei-Zifferblättern und zum Installieren von HWT-Zifferblättern von Drittanbietern, mit zwei Methoden: **Direktinstallation** und **Ersetzen eines vorhandenen Zifferblatts** (das Ersetzen funktioniert auch auf neueren HarmonyOS-Versionen, auf denen die Direktinstallation scheitert). Unterstützt werden WATCH-, GT-, FIT-, BAND- usw. Geräte mit dem kompatiblen Zifferblattprotokoll. Autor: Escosis (github.com/Escosis/WristMirror, Apache-2.0-Lizenz). Dies ist eine inoffizielle Übersetzung, verteilt von Kkaoss969 mit Gateway Assistant.
        - Diese Version (1.2.1) verbessert die Verbindungs- und Zifferblattlisten-Kompatibilität mit einigen Huawei-Uhren. Erkannte Zifferblätter mit langer ID lassen sich jetzt auch über die gewohnte Schaltfläche „Aktivieren“ einschalten.
        ### Nutzungstipps
        - Erste Verbindung: 1) entkopple die Uhr im Bluetooth-Menü des Handys; 2) finde deine Huawei-ID mit der Funktion der App; 3) kopple die Uhr über die App und gib dabei deine Huawei-ID ein.
        - ⚠️ Wichtig: ohne Huawei-ID (oder mit einer falschen) wird die Uhr auf die Werkseinstellungen zurückgesetzt. Wenn die Uhr fragt, ob ihre Daten gelöscht werden sollen, nicht bestätigen.
        - **Schließe vor der Nutzung Huawei Health und entferne es aus den letzten Apps**, damit es den Verbindungskanal nicht belegt und Vorgänge scheitern lässt.
        - **Hole die Huawei-ID** mit der integrierten Funktion. Eine falsche ID kann dazu führen, dass die Uhr fragt, ob ihre Daten gelöscht werden sollen: dann nicht bestätigen, sondern abbrechen und die Konfiguration prüfen.
        - Das Ersetzen **überschreibt das ursprüngliche Zifferblatt**: lade zuerst ein kostenloses Zifferblatt aus Huawei Health herunter (besser aus den offiziellen kostenlosen Zifferblättern als aus dem Zifferblatt-Shop) oder wähle als Ziel eines, das du nicht mehr verwendest. Das Original kannst du wiederherstellen, indem du es erneut aus Huawei Health herunterlädst.
        - WATCH im Vollmodus verwenden die Direktinstallation mit XML- oder kompatiblem Format und unterstützen kein Ersetzen; WATCH im Energiesparmodus und GT-, FIT- usw. Serien verwenden BIN-Ressourcen: die Direktinstallation funktioniert mit Firmware älter als 6.0.0.32, bei neuerer Firmware versuche das Ersetzen.
        - Verbindet sich eine WATCH nach einem Moduswechsel nicht, trenne zuerst die Verbindung und verwende dann **Protokoll neu binden**.
    """, """
        ### О проекте
        - WristMirror — приложение для Android для управления циферблатами часов Huawei и установки сторонних циферблатов HWT двумя способами: **прямая установка** и **замена существующего циферблата** (замена работает и на новых версиях HarmonyOS, где прямая установка не работает). Поддерживаются устройства WATCH, GT, FIT, BAND и др. с совместимым протоколом циферблатов. Автор: Escosis (github.com/Escosis/WristMirror, лицензия Apache-2.0). Это неофициальный перевод, распространяемый Kkaoss969 вместе с Gateway Assistant.
        - В этой версии (1.2.1) улучшена совместимость подключения и списка циферблатов с некоторыми часами Huawei. Распознанные циферблаты с длинным ID теперь тоже можно включить обычной кнопкой «Включить».
        ### Советы по использованию
        - Первое подключение: 1) снимите сопряжение часов в меню Bluetooth телефона; 2) найдите свой Huawei ID с помощью функции приложения; 3) выполните сопряжение часов из приложения, введя свой Huawei ID.
        - ⚠️ Важно: без Huawei ID (или с неверным) часы сбрасываются к заводским настройкам. Если часы предлагают удалить данные, не подтверждайте.
        - Перед использованием **закройте Huawei Health и уберите его из недавних приложений**, чтобы он не занимал канал связи и операции не завершались ошибкой.
        - **Получайте Huawei ID** встроенной функцией. Неверный ID может привести к тому, что часы спросят, удалить ли данные: в этом случае не подтверждайте, отмените и проверьте настройки.
        - Замена **перезаписывает исходный циферблат**: сначала скачайте бесплатный циферблат в Huawei Health (лучше из официальных бесплатных циферблатов, а не из магазина циферблатов) или выберите целью тот, которым больше не пользуетесь. Исходный циферблат можно восстановить, скачав его снова в Huawei Health.
        - WATCH в полном режиме используют прямую установку в формате XML или совместимом формате и не поддерживают замену; WATCH в режиме энергосбережения и серии GT, FIT и др. используют ресурсы BIN: прямая установка работает с прошивкой старше 6.0.0.32, на более новой попробуйте замену.
        - Если после смены режима WATCH не подключается, сначала отключитесь, затем используйте **Заново привязать протокол**.
    """).trimIndent()

    val sections: List<IntroductionSection> = parse(markdown)

    /** 仅解析内置三级标题、列表与行内加粗，不生成可点击链接。 */
    internal fun parse(source: String): List<IntroductionSection> {
        val sections = mutableListOf<IntroductionSection>()
        var title: String? = null
        val items = mutableListOf<IntroductionListItem>()
        fun finishSection() {
            title?.let { sections += IntroductionSection(it, items.toList()) }
            items.clear()
        }
        source.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("### ") -> {
                    finishSection()
                    title = line.removePrefix("### ")
                }
                line.startsWith("- ") && title != null -> {
                    items += IntroductionListItem(parseInlineBold(line.removePrefix("- ")))
                }
            }
        }
        finishSection()
        return sections.toList()
    }

    /** 解析成对的 `**内容**`；空白或未闭合的标记按原文显示。 */
    internal fun parseInlineBold(text: String): List<IntroductionTextPart> {
        val parts = mutableListOf<IntroductionTextPart>()
        var plainStart = 0
        var cursor = 0
        while (true) {
            val open = text.indexOf("**", cursor)
            if (open < 0) break
            val close = text.indexOf("**", open + 2)
            if (close < 0) break
            cursor = close + 2
            val content = text.substring(open + 2, close)
            if (content.isBlank()) continue
            if (open > plainStart) parts += IntroductionTextPart(text.substring(plainStart, open))
            parts += IntroductionTextPart(content, bold = true)
            plainStart = cursor
        }
        if (plainStart < text.length) parts += IntroductionTextPart(text.substring(plainStart))
        return parts
    }
}
