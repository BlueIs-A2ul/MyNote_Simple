package com.mynote.app.ui.freewriting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mynote.app.ui.components.PaperAlertDialog

/**
 * 自由写作时长选择：5 / 10 / 20 分钟快捷项 + 1–120 分钟自定义。
 * 点击快捷项立即开始；自定义需点「开始」。
 */
@Composable
fun FreewritingDurationDialog(
    onDismiss: () -> Unit,
    onStart: (minutes: Int) -> Unit
) {
    var custom by rememberSaveable { mutableStateOf("") }
    val customMinutes = custom.toIntOrNull()
    val customValid = customMinutes != null && FreewritingRules.isValidMinutes(customMinutes)

    PaperAlertDialog(
        onDismissRequest = onDismiss,
        title = "自由写作",
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "接下来只保留当前行（最多 ${FreewritingRules.MAX_VISIBLE_CHARS} 字），" +
                        "结束前只能向前写，不能删除或回看；结束后恢复全部内容。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5, 10, 20).forEach { minutes ->
                        OutlinedButton(
                            onClick = { onStart(minutes) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("$minutes 分钟")
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = custom,
                    onValueChange = { input -> custom = input.filter { it.isDigit() }.take(3) },
                    label = { Text("自定义（分钟）") },
                    supportingText = {
                        if (custom.isNotEmpty() && !customValid) {
                            Text("请输入 1–120 分钟")
                        }
                    },
                    isError = custom.isNotEmpty() && !customValid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { customMinutes?.let { if (customValid) onStart(it) } },
                    enabled = customValid,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("开始")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
