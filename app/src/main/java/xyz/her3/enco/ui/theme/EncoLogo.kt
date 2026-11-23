package xyz.her3.enco.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import xyz.her3.enco.R

@Composable
internal fun EncoLogo(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = modifier)
}
