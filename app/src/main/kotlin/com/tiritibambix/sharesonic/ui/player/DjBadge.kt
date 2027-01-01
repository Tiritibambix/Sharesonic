package com.tiritibambix.sharesonic.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.DjPick

/** Why Auto-DJ chose a song, in words: "Close to Burning Spear · Similar tempo". */
@Composable
internal fun djReasonText(pick: DjPick, max: Int = Int.MAX_VALUE): String {
    val texts = mutableListOf<String>()
    for (reason in pick.reasons) {
        val res = when (reason) {
            DjPick.SIMILAR -> R.string.autodj_reason_similar
            DjPick.TEMPO -> R.string.autodj_reason_tempo
            DjPick.GENRE -> R.string.autodj_reason_genre
            DjPick.ERA -> R.string.autodj_reason_era
            DjPick.KEY -> R.string.autodj_reason_key
            DjPick.VARIETY -> R.string.autodj_reason_variety
            else -> null // saved by a later version
        }
        if (res != null) {
            texts += if (reason == DjPick.SIMILAR) stringResource(res, pick.similarTo.orEmpty()) else stringResource(res)
        }
    }
    if (texts.isEmpty()) return stringResource(R.string.autodj_reason_variety)
    return texts.take(max).joinToString(" · ")
}

/** Line of a queue row for a song Auto-DJ chose. */
@Composable
internal fun DjReasonLine(pick: DjPick) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Default.Headphones,
            contentDescription = stringResource(R.string.autodj_picked),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(12.dp)
        )
        Text(
            djReasonText(pick),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * The same over the large cover, with the main reason only. On the artwork rather than on a
 * line of its own, which would change the size of the cover from one track to the next.
 */
@Composable
internal fun DjCoverBadge(pick: DjPick, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            Icons.Default.Headphones,
            contentDescription = stringResource(R.string.autodj_picked),
            tint = Color.White,
            modifier = Modifier.size(14.dp)
        )
        Text(
            djReasonText(pick, max = 1),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
