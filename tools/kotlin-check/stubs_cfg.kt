@file:Suppress("unused", "UNUSED_PARAMETER")
package com.movtery.zalithlauncher.game.renderer.config
sealed interface ConfigScalar {
    data class StringValue(val value: String) : ConfigScalar
    data class BooleanValue(val value: Boolean) : ConfigScalar
    sealed interface NumberValue : ConfigScalar
    data class IntValue(val value: Int) : NumberValue
    data class DoubleValue(val value: Double) : NumberValue
}
interface RendererConfigStore {
    fun getValue(rendererId: String, entryId: String): ConfigScalar?
    fun putValue(rendererId: String, entryId: String, value: ConfigScalar)
}
object GlobalRendererConfigStore : RendererConfigStore {
    override fun getValue(rendererId: String, entryId: String): ConfigScalar? = null
    override fun putValue(rendererId: String, entryId: String, value: ConfigScalar) {}
}
