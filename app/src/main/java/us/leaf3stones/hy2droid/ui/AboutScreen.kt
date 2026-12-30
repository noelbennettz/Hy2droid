package us.leaf3stones.hy2droid.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import us.leaf3stones.hy2droid.BuildConfig
import us.leaf3stones.hy2droid.R
import us.leaf3stones.hy2droid.data.CoreVersion

/**
 * The one place the project page is written down. The AGPL asks a modified
 * build to offer its source, and a user hunting for a newer version or a bug
 * tracker needs a link that does not depend on an app store listing.
 */
private const val PROJECT_URL = "https://github.com/noelbennettz/Hy2droid"
private const val LICENSE_URL = "$PROJECT_URL/blob/main/LICENSE"
private const val ISSUES_URL = "$PROJECT_URL/issues"

/** Version, core, source and licence — reachable from Settings, never from the home screen. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme

    // The strings have to be resolved here: a click lambda is not composable.
    val version = stringResource(
        R.string.about_version,
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE,
    )
    val noBrowser = stringResource(R.string.about_no_browser)
    // Read from the binary that would actually run, not from the build-time pin.
    var coreVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { coreVersion = CoreVersion.probe(context) }
    fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, noBrowser, Toast.LENGTH_LONG).show()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            HyScreenHeader(stringResource(R.string.about_title), onBack)
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // `@mipmap/ic_launcher` is an adaptive-icon XML, which
                    // `painterResource` cannot load; paint the real foreground
                    // drawable over the real background colour instead.
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colorResource(R.color.ic_launcher_background)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_art),
                            contentDescription = null,
                            modifier = Modifier.size(72.dp),
                        )
                    }
                    Spacer(Modifier.size(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontSize = 22.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.about_tagline),
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = version,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                // No fallback: a version it could not read is better left unsaid.
                coreVersion?.let { core ->
                    Text(
                        text = stringResource(R.string.about_core_version, core),
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                HyGroup {
                    HyNavRow(
                        title = stringResource(R.string.about_github),
                        subtitle = stringResource(R.string.about_github_summary),
                        onClick = { open(PROJECT_URL) },
                        trailingIcon = HyIcons.OpenInNew,
                    )
                    HyRowDivider()
                    HyNavRow(
                        title = stringResource(R.string.about_report_issue),
                        subtitle = stringResource(R.string.about_report_issue_summary),
                        onClick = { open(ISSUES_URL) },
                        trailingIcon = HyIcons.OpenInNew,
                    )
                    HyRowDivider()
                    HyNavRow(
                        title = stringResource(R.string.about_license),
                        subtitle = stringResource(R.string.about_license_summary),
                        onClick = { open(LICENSE_URL) },
                        trailingIcon = HyIcons.OpenInNew,
                    )
                }
                Text(
                    text = stringResource(R.string.about_copyright),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                )
                Text(
                    text = stringResource(R.string.about_third_party),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 24.dp),
                )
            }
        }
    }
}
