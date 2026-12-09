package com.harnessmobile.app.agent

/**
 * Banks, wallets, shops and e-mail: apps where "Sempre neste app" is never offered, because an ordinary-looking tap
 * there moves money or speaks for the user. Matched by package name, which is all the policy sees.
 */
object SensitiveApps {
    private val known = setOf(
        // banks and wallets (BR + global)
        "com.itau", "br.com.bradesco", "com.nu.production", "com.santander.app", "br.com.bb.android", "br.com.gabba.caixa",
        "br.com.intermedium", "com.c6bank.app", "com.picpay", "com.mercadopago.wallet", "com.paypal.android.p2pmobile",
        "br.com.original.bank", "com.btgpactual.pangea", "br.com.xp.carteira", "com.google.android.apps.walletnfcrel",
        "com.samsung.android.spay", "com.revolut.revolut", "com.wise.android",
        // shops
        "com.amazon.mShop.android.shopping", "com.mercadolibre", "com.shopee.br", "com.alibaba.aliexpresshd", "com.luizalabs.mlapp",
        "com.b2w.americanas", "com.b2w.submarino", "com.einnovation.temu", "com.zzkko", "br.com.brainweb.ifood", "com.android.vending",
        // e-mail
        "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail", "ch.protonmail.android",
        "com.samsung.android.email.provider", "com.my.mail",
    )
    private val words = listOf("bank", "banco", "banking", "wallet", "carteira", "pay", "finance", "invest", "corretora", "mail", "shop", "store", "loja")

    private val banks = known.take(18)
    private val bankWords = listOf("bank", "banco", "banking", "wallet", "carteira", "finance", "invest", "corretora")

    fun isSensitive(pkg: String?): Boolean = matches(pkg, known, words)

    /** Banks and wallets only: these lock accounts when they see an Accessibility app from outside the Play Store. */
    fun isBank(pkg: String?): Boolean = matches(pkg, banks, bankWords)

    private fun matches(pkg: String?, list: Collection<String>, keywords: List<String>): Boolean {
        val p = pkg?.lowercase()?.trim().orEmpty()
        if (p.isEmpty()) return false
        if (list.any { p == it.lowercase() || p.startsWith(it.lowercase() + ".") }) return true
        // Match whole package segments (or segment prefixes like "bankapp"), so "com.display" does not hit "pay".
        return p.split('.', '_').any { seg -> keywords.any { w -> seg == w || seg.startsWith(w) || seg.endsWith(w) } }
    }
}
