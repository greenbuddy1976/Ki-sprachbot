package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.screens.BigButton
import com.example.ui.screens.BigOutlinedButton
import com.example.ui.screens.BigText
import com.example.ui.screens.BigTitle

/** Nothing is searched on the internet before the user has pressed yes here or said so. */
@Composable
fun ResearchQuestionCard(query: String, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.research_question),
                style = BigTitle,
                color = MaterialTheme.colorScheme.primary
            )
            Text(stringResource(R.string.research_words, query), style = BigText)
            BigButton(
                text = stringResource(R.string.research_yes),
                icon = Icons.Filled.Search,
                onClick = { onAnswer(true) },
                testTag = "research_yes"
            )
            BigOutlinedButton(
                text = stringResource(R.string.research_no),
                icon = Icons.Filled.Close,
                onClick = { onAnswer(false) },
                testTag = "research_no"
            )
        }
    }
}
