package com.dadosgames.app
import android.app.AlertDialog
import android.content.Context
import android.widget.Toast

object GraphicsProfileDialogHelper {
    fun show(context: Context, onChanged: () -> Unit = {}) {
        val items = GraphicsProfileStore.presets.map { "${it.presetName}\n${it.emulatorCore} • ${it.codec} • VPU: ${it.vpuProfile}" }.toTypedArray()
        val cur = GraphicsProfileStore.presets.indexOfFirst { it.presetName == GraphicsProfileStore.load(context).presetName }.coerceAtLeast(0)
        AlertDialog.Builder(context)
            .setTitle("Perfis Gráficos (TV & Host)")
            .setSingleChoiceItems(items, cur) { d, w ->
                val s = GraphicsProfileStore.saveIndex(context, w)
                Toast.makeText(context, "Perfil ativo: ${s.presetName}", Toast.LENGTH_SHORT).show()
                onChanged(); d.dismiss()
            }
            .setNegativeButton("Fechar", null).show()
    }
}
