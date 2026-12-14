package com.barelybooting.rip.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri

const val PRIVACY_LINK_TAG = "privacy-policy-link"

/**
 * #21: a link to the privacy policy. It is a text link (LinkAnnotation), so TalkBack announces it as a link, and it
 * wraps at large font sizes. Tapping it sends Intent.ACTION_VIEW to the user's browser; nothing is fetched before the
 * tap, and RIPley itself fetches nothing.
 */
@Composable
internal fun PrivacyPolicyLink() {
    val context = LocalContext.current
    var noBrowser by remember { mutableStateOf(false) }
    val linkStyle = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        withLink(
            LinkAnnotation.Url(AboutText.PRIVACY_POLICY_URL, linkStyle) {
                noBrowser = !openPrivacyPolicy(context)
            },
        ) { append(AboutText.PRIVACY_POLICY_LABEL) }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.heightIn(min = 48.dp).padding(vertical = 12.dp).testTag(PRIVACY_LINK_TAG),
    )
    Text(AboutText.PRIVACY_POLICY_NOTE, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
    if (noBrowser) {
        Text(
            AboutText.PRIVACY_POLICY_NO_BROWSER,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * Opens the privacy policy with ACTION_VIEW. False when no app can handle it. The address is the fixed constant, never
 * a parameter: ClosedSurfaceTest allows app launches in this file only, and only for this address.
 */
private fun openPrivacyPolicy(context: Context): Boolean = try {
    context.startActivity(
        Intent(Intent.ACTION_VIEW, AboutText.PRIVACY_POLICY_URL.toUri()).addCategory(Intent.CATEGORY_BROWSABLE),
    )
    true
} catch (e: ActivityNotFoundException) {
    false
}
