package com.harnessmobile.app.compat

/** What to do on a given vendor so Android does not freeze Digit in the background. Pure data, easy to extend and test. */
data class OemGuide(
    val family: String,
    val steps: List<String>,
    /** Vendor screens to try in order (package to class); the first one that opens wins. */
    val screens: List<Pair<String, String>>,
)

object OemGuides {
    private val generic = OemGuide(
        "Android",
        listOf(
            "Configurações › Apps › Digit › Bateria › Sem restrições (ou Não otimizar).",
            "Se o app for fechado sozinho, fixe-o nos recentes (cadeado) e ative \"Permitir atividade em segundo plano\".",
        ),
        emptyList(),
    )

    private val guides: List<Pair<Regex, OemGuide>> = listOf(
        Regex("xiaomi|redmi|poco|blackshark") to OemGuide(
            "Xiaomi / Redmi / POCO (MIUI e HyperOS)",
            listOf(
                "Segurança › Permissões › Início automático › ligue o Digit.",
                "Configurações › Apps › Digit › Economia de bateria › Sem restrições.",
                "Nos recentes, segure o cartão do Digit e toque no cadeado para não ser encerrado.",
                "Se a Acessibilidade perder a permissão, reative em Acessibilidade › Apps instalados › Digit.",
            ),
            listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ),
        Regex("samsung") to OemGuide(
            "Samsung (One UI)",
            listOf(
                "Configurações › Bateria › Limites de uso em segundo plano › Apps que nunca hibernam › adicione o Digit.",
                "Desligue \"Colocar apps não usados para dormir\" ou tire o Digit da lista de apps dormindo.",
                "Na Acessibilidade, o Digit fica em Apps instalados.",
            ),
            listOf("com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity"),
        ),
        Regex("huawei|honor") to OemGuide(
            "Huawei / Honor",
            listOf(
                "Configurações › Bateria › Inicialização de apps › Digit › Gerenciar manualmente e ligue as três opções.",
                "Desligue a otimização de bateria do Digit.",
            ),
            listOf(
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
            ),
        ),
        Regex("oppo|realme|oneplus|oplus") to OemGuide(
            "OPPO / Realme / OnePlus (ColorOS e OxygenOS)",
            listOf(
                "Configurações › Bateria › Digit › Permitir atividade em segundo plano e Permitir início automático.",
                "Em Gerenciador de apps, ative o início automático do Digit.",
            ),
            listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
                "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
            ),
        ),
        Regex("vivo|iqoo") to OemGuide(
            "vivo / iQOO (Funtouch e OriginOS)",
            listOf(
                "i Manager › Gerenciador de apps › Início automático › ligue o Digit.",
                "Configurações › Bateria › Consumo em segundo plano › Digit › Permitir.",
            ),
            listOf("com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.PurviewTabActivity"),
        ),
        Regex("motorola|lenovo") to OemGuide(
            "Motorola / Lenovo",
            listOf("Configurações › Bateria › Otimização de bateria › Todos os apps › Digit › Não otimizar."),
            emptyList(),
        ),
        Regex("tecno|infinix|itel|transsion") to OemGuide(
            "Tecno / Infinix / itel",
            listOf(
                "Gerenciador do telefone › Gerenciador de início automático › ligue o Digit.",
                "Configurações › Bateria › Digit › Sem restrições.",
            ),
            emptyList(),
        ),
        Regex("asus") to OemGuide(
            "ASUS",
            listOf("Gerenciador móvel › Início automático › ligue o Digit.", "Bateria › Digit › Sem restrições."),
            emptyList(),
        ),
        Regex("google|nothing") to generic.copy(family = "Pixel / Nothing / Android puro"),
    )

    fun forDevice(manufacturer: String, brand: String): OemGuide {
        val key = "$manufacturer $brand".lowercase()
        return guides.firstOrNull { (re, _) -> re.containsMatchIn(key) }?.second ?: generic
    }
}
