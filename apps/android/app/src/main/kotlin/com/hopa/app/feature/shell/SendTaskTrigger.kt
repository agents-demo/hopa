package com.hopa.app.feature.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The shell's small "send to my computer" chip; shown only while signed in. */
@Composable
fun SendTaskTrigger(
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
) {
    Box(modifier = modifier.statusBarsPadding().padding(top = 64.dp, end = 12.dp)) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 2.dp,
            onClick = onOpen,
        ) {
            Text(
                "Send to PC",
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
