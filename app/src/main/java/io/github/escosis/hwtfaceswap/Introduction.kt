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
        - 该版本（1.2.2）主要改善了部分定制款手表的扫描识别和不完整表盘列表的兼容性。个别表盘缺少版本时，其他满足条件的表盘不再一律只能查看。
        ### 使用建议（必看！！！）
        - 使用前请先**退出运动健康并清理其后台**，避免同时占用连接通道导致操作失败。
        - 建议使用内置功能**获取华为 ID**。填写错误可能导致手表询问是否清空数据，遇到此提示请勿确认，应取消并核对配置。
        - 通过鸿蒙卓易通安装使用的用户，注意文件选择器的根目录实际为文件管理中的**兼容应用数据**目录。
        - 正确的 HWT 文件有**三种格式**，安装方法也有**直装**和**替换**两种，其对不同设备的兼容性不同，详细说明将在选择 HWT 后提供，请**阅读后再操作**！
        - 替换会**覆盖原表盘**，请先从运动健康下载免费表盘（建议从“官方免费表盘”中下载而非“表盘市场”中），或选择不再使用的表盘作为目标。原表盘可重新从运动健康中下载恢复。
        - WATCH 系列切换模式后，若无法连接，可先断开连接，再使用**重新协议绑定**。
    """, """
        ### Descrizione del progetto
        - WristMirror è un'app Android per gestire i quadranti degli smartwatch Huawei e installare quadranti HWT di terze parti, con due metodi: **installazione diretta** e **sostituzione di un quadrante esistente** (la sostituzione funziona anche sulle versioni HarmonyOS più recenti, dove l'installazione diretta non va). Supporta i dispositivi WATCH, GT, FIT, BAND ecc. che usano il protocollo quadranti compatibile. Autore: Escosis (github.com/Escosis/WristMirror, licenza Apache-2.0). Questa è una traduzione non ufficiale, distribuita da Kkaoss969 con Gateway Assistant.
        - Questa versione (1.2.2) migliora soprattutto il riconoscimento durante la ricerca di alcuni watch in edizione personalizzata e la compatibilità con elenchi dei quadranti incompleti. Se a qualche quadrante manca la versione, gli altri quadranti idonei non restano più tutti in sola visualizzazione.
        ### Consigli d'uso (da leggere!!!)
        - Prima dell'uso **chiudi Huawei Health e rimuovila anche dalle app in background**, per evitare che occupi il canale di connessione e faccia fallire le operazioni.
        - Si consiglia di **ottenere l'ID Huawei** con la funzione integrata. Un ID errato può far chiedere al watch se cancellare i dati: in quel caso non confermare, annulla e controlla la configurazione.
        - Se usi l'app tramite Zhuoyitong su HarmonyOS, nota che la cartella principale del selettore file è in realtà la cartella **Dati app compatibili** di Gestione file.
        - I file HWT validi hanno **tre formati** e i metodi di installazione sono due, **diretta** e **sostituzione**, con compatibilità diversa a seconda del dispositivo. Le spiegazioni dettagliate compaiono dopo aver scelto l'HWT: **leggile prima di procedere**!
        - La sostituzione **sovrascrive il quadrante originale**: scarica prima un quadrante gratuito da Huawei Health (meglio dalla sezione dei quadranti gratuiti ufficiali che dal negozio quadranti), oppure scegli come destinazione un quadrante che non usi più. Il quadrante originale si può ripristinare riscaricandolo da Huawei Health.
        - Se dopo aver cambiato modalità un WATCH non si connette, disconnettiti e poi usa **Riassocia protocollo**.
    """, """
        ### About the project
        - WristMirror is an Android app to manage Huawei watch faces and install third-party HWT watch faces, with two methods: **direct install** and **replacing an existing watch face** (replacement also works on newer HarmonyOS versions where direct install fails). It supports WATCH, GT, FIT, BAND etc. devices using the compatible watch face protocol. Author: Escosis (github.com/Escosis/WristMirror, Apache-2.0 license). This is an unofficial translation, distributed by Kkaoss969 with Gateway Assistant.
        - This version (1.2.2) mainly improves scan recognition of some custom-edition watches and compatibility with incomplete watch face lists. When some watch faces lack a version, the other eligible ones are no longer all view-only.
        ### Usage tips (must read!!!)
        - Before use, **close Huawei Health and remove it from recent apps**, so it doesn't hold the connection channel and make operations fail.
        - **Get the Huawei ID** with the built-in feature. A wrong ID may make the watch ask whether to erase its data: if that happens don't confirm, cancel and check the configuration.
        - If you use the app through Zhuoyitong on HarmonyOS, note that the file picker's root folder is actually the **Compatible app data** folder in Files.
        - Valid HWT files come in **three formats**, and there are two install methods, **direct** and **replacement**, with different compatibility per device. Detailed instructions appear after you pick an HWT: **read them before proceeding**!
        - Replacement **overwrites the original watch face**: first download a free watch face from Huawei Health (better from the official free watch faces than from the watch face store), or pick one you no longer use as the target. You can restore the original by downloading it again from Huawei Health.
        - If a WATCH won't connect after switching mode, disconnect first, then use **Re-bind protocol**.
    """, """
        ### Sobre el proyecto
        - WristMirror es una app Android para gestionar esferas de relojes Huawei e instalar esferas HWT de terceros, con dos métodos: **instalación directa** y **sustitución de una esfera existente** (la sustitución funciona también en las versiones recientes de HarmonyOS donde la instalación directa falla). Es compatible con dispositivos WATCH, GT, FIT, BAND, etc. con el protocolo de esferas compatible. Autor: Escosis (github.com/Escosis/WristMirror, licencia Apache-2.0). Esta es una traducción no oficial, distribuida por Kkaoss969 con Gateway Assistant.
        - Esta versión (1.2.2) mejora sobre todo el reconocimiento en la búsqueda de algunos relojes de edición personalizada y la compatibilidad con listas de esferas incompletas. Si a alguna esfera le falta la versión, las demás esferas válidas ya no quedan todas solo para ver.
        ### Consejos de uso (¡¡¡imprescindible!!!)
        - Antes de usarla, **cierra Huawei Health y quítala de las apps recientes**, para que no ocupe el canal de conexión y haga fallar las operaciones.
        - **Obtén el ID de Huawei** con la función integrada. Un ID incorrecto puede hacer que el reloj pregunte si borrar sus datos: en ese caso no confirmes, cancela y revisa la configuración.
        - Si usas la app a través de Zhuoyitong en HarmonyOS, ten en cuenta que la carpeta raíz del selector de archivos es en realidad la carpeta **Datos de apps compatibles** del gestor de archivos.
        - Los archivos HWT válidos tienen **tres formatos** y hay dos métodos de instalación, **directa** y **sustitución**, con compatibilidad distinta según el dispositivo. Las explicaciones detalladas aparecen tras elegir el HWT: **¡léelas antes de continuar**!
        - La sustitución **sobrescribe la esfera original**: descarga primero una esfera gratuita desde Huawei Health (mejor de las esferas gratuitas oficiales que de la tienda de esferas), o elige como destino una que ya no uses. Puedes recuperar la original volviendo a descargarla desde Huawei Health.
        - Si tras cambiar de modo un WATCH no se conecta, desconéctate primero y luego usa **Volver a vincular protocolo**.
    """, """
        ### À propos du projet
        - WristMirror est une app Android pour gérer les cadrans des montres Huawei et installer des cadrans HWT tiers, avec deux méthodes : **installation directe** et **remplacement d'un cadran existant** (le remplacement fonctionne aussi sur les versions récentes de HarmonyOS où l'installation directe échoue). Elle prend en charge les appareils WATCH, GT, FIT, BAND, etc. utilisant le protocole de cadrans compatible. Auteur : Escosis (github.com/Escosis/WristMirror, licence Apache-2.0). Ceci est une traduction non officielle, distribuée par Kkaoss969 avec Gateway Assistant.
        - Cette version (1.2.2) améliore surtout la détection lors de la recherche de certaines montres en édition personnalisée et la compatibilité avec les listes de cadrans incomplètes. Si la version manque pour certains cadrans, les autres cadrans éligibles ne sont plus tous en lecture seule.
        ### Conseils d'utilisation (à lire absolument !!!)
        - Avant l'utilisation, **fermez Huawei Health et retirez-la des apps récentes**, pour qu'elle n'occupe pas le canal de connexion et ne fasse pas échouer les opérations.
        - **Obtenez l'ID Huawei** avec la fonction intégrée. Un ID erroné peut amener la montre à demander d'effacer ses données : dans ce cas ne confirmez pas, annulez et vérifiez la configuration.
        - Si vous utilisez l'app via Zhuoyitong sur HarmonyOS, notez que le dossier racine du sélecteur de fichiers est en réalité le dossier **Données des apps compatibles** du gestionnaire de fichiers.
        - Les fichiers HWT valides existent en **trois formats** et il y a deux méthodes d'installation, **directe** et **remplacement**, dont la compatibilité varie selon l'appareil. Les explications détaillées s'affichent après le choix du HWT : **lisez-les avant de continuer** !
        - Le remplacement **écrase le cadran d'origine** : téléchargez d'abord un cadran gratuit depuis Huawei Health (plutôt parmi les cadrans gratuits officiels que dans la boutique de cadrans), ou choisissez comme cible un cadran que vous n'utilisez plus. Vous pouvez restaurer l'original en le retéléchargeant depuis Huawei Health.
        - Si une WATCH ne se connecte plus après un changement de mode, déconnectez-vous d'abord, puis utilisez **Réassocier le protocole**.
    """, """
        ### Sobre o projeto
        - O WristMirror é uma app Android para gerir mostradores de relógios Huawei e instalar mostradores HWT de terceiros, com dois métodos: **instalação direta** e **substituição de um mostrador existente** (a substituição funciona também nas versões recentes do HarmonyOS em que a instalação direta falha). Suporta dispositivos WATCH, GT, FIT, BAND, etc. com o protocolo de mostradores compatível. Autor: Escosis (github.com/Escosis/WristMirror, licença Apache-2.0). Esta é uma tradução não oficial, distribuída por Kkaoss969 com o Gateway Assistant.
        - Esta versão (1.2.2) melhora sobretudo o reconhecimento na pesquisa de alguns relógios de edição personalizada e a compatibilidade com listas de mostradores incompletas. Se faltar a versão a algum mostrador, os outros mostradores elegíveis já não ficam todos só para consulta.
        ### Conselhos de utilização (leitura obrigatória!!!)
        - Antes de usar, **feche a Huawei Health e remova-a das apps recentes**, para não ocupar o canal de ligação e fazer falhar as operações.
        - **Obtenha o ID Huawei** com a função integrada. Um ID errado pode fazer o relógio perguntar se quer apagar os dados: nesse caso não confirme, cancele e verifique a configuração.
        - Se usar a app através do Zhuoyitong no HarmonyOS, note que a pasta raiz do seletor de ficheiros é na verdade a pasta **Dados de apps compatíveis** do gestor de ficheiros.
        - Os ficheiros HWT válidos têm **três formatos** e há dois métodos de instalação, **direta** e **substituição**, com compatibilidade diferente consoante o dispositivo. As explicações detalhadas aparecem depois de escolher o HWT: **leia-as antes de avançar**!
        - A substituição **sobrescreve o mostrador original**: transfira primeiro um mostrador gratuito da Huawei Health (de preferência dos mostradores gratuitos oficiais e não da loja de mostradores), ou escolha como destino um que já não use. Pode recuperar o original transferindo-o de novo da Huawei Health.
        - Se depois de mudar de modo um WATCH não se ligar, desligue primeiro e depois use **Voltar a associar protocolo**.
    """, """
        ### Sobre o projeto
        - O WristMirror é um app Android para gerenciar mostradores de relógios Huawei e instalar mostradores HWT de terceiros, com dois métodos: **instalação direta** e **substituição de um mostrador existente** (a substituição funciona também nas versões recentes do HarmonyOS em que a instalação direta falha). É compatível com dispositivos WATCH, GT, FIT, BAND etc. com o protocolo de mostradores compatível. Autor: Escosis (github.com/Escosis/WristMirror, licença Apache-2.0). Esta é uma tradução não oficial, distribuída por Kkaoss969 com o Gateway Assistant.
        - Esta versão (1.2.2) melhora principalmente o reconhecimento na busca de alguns relógios de edição personalizada e a compatibilidade com listas de mostradores incompletas. Se faltar a versão em algum mostrador, os outros mostradores elegíveis não ficam mais todos só para visualização.
        ### Dicas de uso (leitura obrigatória!!!)
        - Antes de usar, **feche o Huawei Health e remova-o dos apps recentes**, para ele não ocupar o canal de conexão e fazer as operações falharem.
        - **Obtenha o ID Huawei** com a função integrada. Um ID errado pode fazer o relógio perguntar se quer apagar os dados: nesse caso não confirme, cancele e verifique a configuração.
        - Se você usa o app pelo Zhuoyitong no HarmonyOS, observe que a pasta raiz do seletor de arquivos é na verdade a pasta **Dados de apps compatíveis** do gerenciador de arquivos.
        - Os arquivos HWT válidos têm **três formatos** e há dois métodos de instalação, **direta** e **substituição**, com compatibilidade diferente conforme o dispositivo. As explicações detalhadas aparecem depois de escolher o HWT: **leia antes de prosseguir**!
        - A substituição **sobrescreve o mostrador original**: baixe primeiro um mostrador gratuito pelo Huawei Health (de preferência dos mostradores gratuitos oficiais, não da loja de mostradores), ou escolha como destino um que você não usa mais. Você pode recuperar o original baixando-o de novo pelo Huawei Health.
        - Se depois de mudar de modo um WATCH não conectar, desconecte primeiro e depois use **Vincular protocolo de novo**.
    """, """
        ### За проекта
        - WristMirror е приложение за Android за управление на циферблати на часовници Huawei и инсталиране на HWT циферблати от трети страни, с два метода: **директно инсталиране** и **замяна на съществуващ циферблат** (замяната работи и на по-новите версии на HarmonyOS, където директното инсталиране не работи). Поддържа устройства WATCH, GT, FIT, BAND и др. със съвместимия протокол за циферблати. Автор: Escosis (github.com/Escosis/WristMirror, лиценз Apache-2.0). Това е неофициален превод, разпространяван от Kkaoss969 с Gateway Assistant.
        - Тази версия (1.2.2) подобрява основно разпознаването при търсене на някои часовници със специално издание и съвместимостта с непълни списъци с циферблати. Ако на някой циферблат липсва версия, останалите подходящи циферблати вече не са всички само за преглед.
        ### Съвети за употреба (задължително прочетете!!!)
        - Преди употреба **затворете Huawei Health и я махнете от последните приложения**, за да не заема канала за връзка и да не проваля операциите.
        - **Вземете Huawei ID** с вградената функция. Грешен ID може да накара часовника да попита дали да изтрие данните си: тогава не потвърждавайте, отменете и проверете настройките.
        - Ако използвате приложението чрез Zhuoyitong в HarmonyOS, имайте предвид, че основната папка на избора на файлове всъщност е папката **Данни на съвместими приложения** във Файлове.
        - Валидните HWT файлове са в **три формата**, а методите за инсталиране са два, **директно** и **замяна**, с различна съвместимост според устройството. Подробните обяснения се показват след избор на HWT: **прочетете ги, преди да продължите**!
        - Замяната **презаписва оригиналния циферблат**: първо изтеглете безплатен циферблат от Huawei Health (по-добре от официалните безплатни циферблати, отколкото от магазина за циферблати) или изберете за цел такъв, който вече не използвате. Оригиналът може да се възстанови, като го изтеглите отново от Huawei Health.
        - Ако след смяна на режима WATCH не се свързва, първо прекъснете връзката, после използвайте **Ново обвързване на протокола**.
    """, """
        ### Proje hakkında
        - WristMirror, Huawei saat kadranlarını yönetmek ve üçüncü taraf HWT kadranları yüklemek için bir Android uygulamasıdır; iki yöntem sunar: **doğrudan yükleme** ve **mevcut bir kadranı değiştirme** (değiştirme, doğrudan yüklemenin çalışmadığı yeni HarmonyOS sürümlerinde de çalışır). Uyumlu kadran protokolünü kullanan WATCH, GT, FIT, BAND vb. cihazları destekler. Geliştirici: Escosis (github.com/Escosis/WristMirror, Apache-2.0 lisansı). Bu, Kkaoss969 tarafından Gateway Assistant ile dağıtılan resmî olmayan bir çeviridir.
        - Bu sürüm (1.2.2) özellikle bazı özel sürüm saatlerin taramada tanınmasını ve eksik kadran listeleriyle uyumluluğu iyileştirir. Bazı kadranların sürümü eksik olduğunda, uygun diğer kadranlar artık topluca yalnızca görüntülenebilir olmaz.
        ### Kullanım önerileri (mutlaka okuyun!!!)
        - Kullanmadan önce **Huawei Health'i kapatın ve son uygulamalardan kaldırın**; böylece bağlantı kanalını meşgul edip işlemlerin başarısız olmasına yol açmaz.
        - **Huawei ID'yi** yerleşik özellikle **alın**. Yanlış bir ID, saatin verilerini silmeyi sormasına yol açabilir: bu durumda onaylamayın, iptal edip yapılandırmayı kontrol edin.
        - Uygulamayı HarmonyOS'ta Zhuoyitong üzerinden kullanıyorsanız, dosya seçicinin kök klasörünün aslında Dosyalar'daki **Uyumlu uygulama verileri** klasörü olduğunu unutmayın.
        - Geçerli HWT dosyalarının **üç biçimi** vardır ve iki yükleme yöntemi bulunur, **doğrudan** ve **değiştirme**; uyumlulukları cihaza göre değişir. Ayrıntılı açıklamalar HWT seçildikten sonra gösterilir: **devam etmeden önce okuyun**!
        - Değiştirme **orijinal kadranın üzerine yazar**: önce Huawei Health'ten ücretsiz bir kadran indirin (kadran mağazası yerine resmî ücretsiz kadranlardan) veya artık kullanmadığınız bir kadranı hedef olarak seçin. Orijinal kadranı Huawei Health'ten yeniden indirerek geri yükleyebilirsiniz.
        - Mod değiştirdikten sonra bir WATCH bağlanmıyorsa önce bağlantıyı kesin, sonra **Protokolü yeniden bağla**yı kullanın.
    """, """
        ### Über das Projekt
        - WristMirror ist eine Android-App zum Verwalten von Huawei-Zifferblättern und zum Installieren von HWT-Zifferblättern von Drittanbietern, mit zwei Methoden: **Direktinstallation** und **Ersetzen eines vorhandenen Zifferblatts** (das Ersetzen funktioniert auch auf neueren HarmonyOS-Versionen, auf denen die Direktinstallation scheitert). Unterstützt werden WATCH-, GT-, FIT-, BAND- usw. Geräte mit dem kompatiblen Zifferblattprotokoll. Autor: Escosis (github.com/Escosis/WristMirror, Apache-2.0-Lizenz). Dies ist eine inoffizielle Übersetzung, verteilt von Kkaoss969 mit Gateway Assistant.
        - Diese Version (1.2.2) verbessert vor allem die Erkennung einiger Sondereditions-Uhren bei der Suche und die Kompatibilität mit unvollständigen Zifferblattlisten. Fehlt bei einzelnen Zifferblättern die Version, sind die übrigen geeigneten Zifferblätter nicht mehr alle nur ansehbar.
        ### Nutzungstipps (unbedingt lesen!!!)
        - **Schließe vor der Nutzung Huawei Health und entferne es aus den letzten Apps**, damit es den Verbindungskanal nicht belegt und Vorgänge scheitern lässt.
        - **Hole die Huawei-ID** mit der integrierten Funktion. Eine falsche ID kann dazu führen, dass die Uhr fragt, ob ihre Daten gelöscht werden sollen: dann nicht bestätigen, sondern abbrechen und die Konfiguration prüfen.
        - Wenn du die App über Zhuoyitong unter HarmonyOS nutzt: Der Stammordner der Dateiauswahl ist in Wirklichkeit der Ordner **Daten kompatibler Apps** in der Dateiverwaltung.
        - Gültige HWT-Dateien gibt es in **drei Formaten**, und es gibt zwei Installationsarten, **direkt** und **Ersetzen**, mit je nach Gerät unterschiedlicher Kompatibilität. Ausführliche Hinweise erscheinen nach der Auswahl der HWT: **lies sie, bevor du weitermachst**!
        - Das Ersetzen **überschreibt das ursprüngliche Zifferblatt**: lade zuerst ein kostenloses Zifferblatt aus Huawei Health herunter (besser aus den offiziellen kostenlosen Zifferblättern als aus dem Zifferblatt-Shop) oder wähle als Ziel eines, das du nicht mehr verwendest. Das Original kannst du wiederherstellen, indem du es erneut aus Huawei Health herunterlädst.
        - Verbindet sich eine WATCH nach einem Moduswechsel nicht, trenne zuerst die Verbindung und verwende dann **Protokoll neu binden**.
    """, """
        ### О проекте
        - WristMirror — приложение для Android для управления циферблатами часов Huawei и установки сторонних циферблатов HWT двумя способами: **прямая установка** и **замена существующего циферблата** (замена работает и на новых версиях HarmonyOS, где прямая установка не работает). Поддерживаются устройства WATCH, GT, FIT, BAND и др. с совместимым протоколом циферблатов. Автор: Escosis (github.com/Escosis/WristMirror, лицензия Apache-2.0). Это неофициальный перевод, распространяемый Kkaoss969 вместе с Gateway Assistant.
        - В этой версии (1.2.2) в основном улучшено распознавание некоторых часов специальных серий при поиске и совместимость с неполными списками циферблатов. Если у отдельных циферблатов нет версии, остальные подходящие циферблаты больше не становятся все доступными только для просмотра.
        ### Советы по использованию (обязательно прочитайте!!!)
        - Перед использованием **закройте Huawei Health и уберите его из недавних приложений**, чтобы он не занимал канал связи и операции не завершались ошибкой.
        - **Получайте Huawei ID** встроенной функцией. Неверный ID может привести к тому, что часы спросят, удалить ли данные: в этом случае не подтверждайте, отмените и проверьте настройки.
        - Если вы используете приложение через Zhuoyitong в HarmonyOS, учтите, что корневая папка выбора файлов на самом деле — папка **Данные совместимых приложений** в Файлах.
        - Корректные файлы HWT бывают **трёх форматов**, а способов установки два, **прямая** и **замена**, с разной совместимостью для разных устройств. Подробные пояснения появятся после выбора HWT: **прочитайте их, прежде чем продолжать**!
        - Замена **перезаписывает исходный циферблат**: сначала скачайте бесплатный циферблат в Huawei Health (лучше из официальных бесплатных циферблатов, а не из магазина циферблатов) или выберите целью тот, которым больше не пользуетесь. Исходный циферблат можно восстановить, скачав его снова в Huawei Health.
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
