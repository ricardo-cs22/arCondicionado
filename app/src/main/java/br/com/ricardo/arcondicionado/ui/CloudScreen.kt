package br.com.ricardo.arcondicionado.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Text
import br.com.ricardo.arcondicionado.CloudUi

/**
 * Conta Daikin Smart AC (a mesma do celular). Com ela o relógio controla o ar fora de casa,
 * pela nuvem da Daikin. A senha fica cifrada no relógio (Android Keystore).
 */
@Composable
fun CloudScreen(cloud: CloudUi, onLogin: (String, String) -> Unit, onLogout: () -> Unit) {
    var email by rememberSaveable { mutableStateOf(cloud.email.orEmpty()) }
    var password by rememberSaveable { mutableStateOf("") }

    RoundCanvas {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(top = 26.dp, bottom = 30.dp, start = 18.dp, end = 18.dp),
        ) {
            item { ScreenTitle("Conta Daikin") }
            if (cloud.loggedIn) {
                item {
                    Text(
                        cloud.email.orEmpty(), color = Palette.Text, fontSize = 12.sp,
                        textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Text(
                        "Fora de casa, o relógio usa a nuvem da Daikin.",
                        color = Palette.TextSecondary, fontSize = 10.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                cloud.error?.let { item { ErrorText(it) } }
                item { PillButton("Sair da conta", onLogout, accent = Palette.Error) }
            } else {
                item {
                    Text(
                        "Mesma conta do app do celular, para usar fora de casa.",
                        color = Palette.TextSecondary, fontSize = 10.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Field(email, { email = it }, "E-mail", KeyboardType.Email, ImeAction.Next)
                }
                item {
                    Field(
                        password, { password = it }, "Senha", KeyboardType.Password, ImeAction.Done,
                        secret = true, onDone = { onLogin(email, password) },
                    )
                }
                cloud.error?.let { item { ErrorText(it) } }
                item {
                    PillButton(if (cloud.busy) "Entrando…" else "Entrar", { if (!cloud.busy) onLogin(email, password) })
                }
            }
        }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(text, color = Palette.Error, fontSize = 10.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    type: KeyboardType,
    action: ImeAction,
    secret: Boolean = false,
    onDone: () -> Unit = {},
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Surface, shape)
            .border(1.dp, Palette.Divider, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) Text(hint, color = Palette.TextSecondary, fontSize = 12.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Palette.Text, fontSize = 12.sp),
            cursorBrush = SolidColor(Palette.Cyan),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = action, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
