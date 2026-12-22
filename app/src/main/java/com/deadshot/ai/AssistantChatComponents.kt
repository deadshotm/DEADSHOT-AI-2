package com.deadshot.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Small, stateless chat row kept outside the screen state holder.
 * Selection is enabled so long answers can be copied without adding extra controls.
 */
@Composable
internal fun AssistantChatMessage(
    isUser: Boolean,
    message: String,
    onSpeak: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) androidx.compose.foundation.layout.Arrangement.End
            else androidx.compose.foundation.layout.Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        Card(
            modifier = Modifier.widthIn(max = 360.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isUser) Color(0xFF202E46) else Color(0xFF11151D)
            ),
            shape = RoundedCornerShape(
                topStart = 17.dp,
                topEnd = 17.dp,
                bottomStart = if (isUser) 17.dp else 5.dp,
                bottomEnd = if (isUser) 5.dp else 17.dp
            )
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                Text(
                    if (isUser) "YOU" else "DEADSHOT",
                    color = if (isUser) Color(0xFF9CC7FF) else Color(0xFF55DFFF),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                SelectionContainer {
                    Text(
                        text = message,
                        color = Color(0xFFF1F3F6),
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                }
                if (!isUser) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                        TextButton(onClick = onSpeak) { Text("SPEAK", fontSize = 9.sp) }
                    }
                }
            }
        }
    }
}
