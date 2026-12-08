package com.harnessmobile.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveActionsTest {
    @Test
    fun `buttons that send, pay, buy, confirm or delete are sensitive`() {
        listOf(
            "Enviar", "Enviar mensagem", "Send", "Submit", "Pagar R$ 49,90", "Pay now", "Comprar agora", "Finalizar compra",
            "Confirmar pedido", "Place order", "Transferir", "Apagar conta", "Delete", "Publicar", "Ligar", "  enviar ", "…Enviar",
        ).forEach { assertTrue(it, SensitiveActions.isSensitiveLabel(it)) }
    }

    @Test
    fun `ordinary controls are not`() {
        listOf("Nome", "Próximo", "Voltar", "Cancelar", "Não enviar", "Pesquisar", "Salvar", "Resending soon", "Sending…", "", "Lanterna")
            .forEach { assertFalse(it, SensitiveActions.isSensitiveLabel(it)) }
        assertFalse(SensitiveActions.isSensitiveLabel(null))
    }

    @Test
    fun `asking for help and switching phone settings do not ask for approval`() {
        listOf("Pedir ajuda", "Ligar o modo escuro", "Desligar Wi-Fi", "Ligar a lanterna", "Ligar Bluetooth", "Ligar não perturbe")
            .forEach { assertFalse(it, SensitiveActions.isSensitiveLabel(it)) }
        listOf("Ligar para Maria", "Pedir agora", "Ligar", "Chamar Uber")
            .forEach { assertTrue(it, SensitiveActions.isSensitiveLabel(it)) }
    }

    @Test
    fun `the approval card names the button, the app and the form contents`() {
        val text = SensitiveActions.describeTap(listOf("Nome", "Enviar"), "com.exemplo.app", "• Nome: Ana\n• Senha: ••••••")
        assertTrue(text.startsWith("Tocar em «Enviar» no app com.exemplo.app"))
        assertTrue(text.contains("• Nome: Ana"))
        assertEquals("Tocar em «Enviar»", SensitiveActions.describeTap(listOf("Enviar"), null, ""))
    }
}
