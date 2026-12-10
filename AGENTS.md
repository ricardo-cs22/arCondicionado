# Ar-Condicionado (Wear OS): contexto do projeto para assistentes de IA

> Este arquivo explica o projeto para um assistente de IA (ChatGPT, Codex, Claude etc.) que vá ler, alterar, compilar ou instalar este código. Leia tudo antes de mexer.

## 1. O que é

App para **relógio Samsung Galaxy Watch8 (Wear OS)** que controla o **ar-condicionado Daikin** da casa do usuário. Faz o papel do app de celular **"Daikin Smart AC"** (versão brasileira), mas direto no pulso.

- Controle **local**: em casa, o relógio fala direto com o aparelho pela **Wi-Fi**.
- Controle pela **nuvem** (opcional): fora de casa (dados móveis/internet do celular), usa a mesma conta do app do celular (Ajustes → **Conta Daikin**). Veja a seção 4.8.
- O protocolo é o mesmo da biblioteca **oficial** da Daikin Brasil, [`pyiotdevice`](https://github.com/daikin-br/pyiotdevice) (licença MIT), usada pela integração do Home Assistant [`daikin_br`](https://github.com/daikin-br/ha-custom-integration).
- Uso pessoal: o APK é assinado com a chave de debug e instalado via `adb`. Não está na Play Store.

## 2. Funcionalidades

| Função | Como o usuário faz no relógio |
|---|---|
| Ver o estado | Abre o app: nome + pílula de estado, temperatura desejada grande dentro de um arco, ambiente e externa, modo e ventilação |
| Ligar / desligar | Botão redondo central (anel verde = ligado, cinza = desligado), com vibração |
| Temperatura | **Girar o aro** (1 clique = 1 °C, horário aumenta). Alternativa por toque: tocar no número (ou Ajustes → "Ajustar por toque") abre uma tela com − / +. Muda na tela na hora e envia 0,7 s depois que a pessoa para |
| Modo | Barra inferior, metade esquerda → lista: Frio, Seco, Ventilar, Automático (e Quente, se o aparelho suportar) |
| Ventilação | Barra inferior, metade direita → lista: Automático, Silencioso, Velocidade 1 a 5 |
| Ajustes | Deslizar a tela principal para a esquerda: conexão, IP, firmware, procurar aparelhos, trocar aparelho |
| Vários aparelhos | Com mais de um configurado, o app abre numa lista; cada item mostra o resumo (ex.: "24° · Frio · Ligado") |
| Atualização automática | A cada 10 s, só enquanto o app está na tela (economiza bateria) |
| Achar o aparelho na rede | Tenta o último IP que funcionou e o IP configurado; se falhar, procura por mDNS (`_iota._tcp`) |

Regras da tela, iguais às da integração oficial:
- Temperatura desativada nos modos **Seco** e **Ventilar**, e com o aparelho desligado.
- Faixa de temperatura: Frio 18–32 °C, Quente 10–30 °C, Automático 18–30 °C. Passo de 1 °C.
- Escolher um modo também **liga** o aparelho. No modo Seco, a ventilação vai para Automático.

## 3. Estrutura do código

```
arCondicionado/
├── AGENTS.md                      ← este arquivo
├── local.properties               ← SDK + chaves dos aparelhos (FORA do git, nunca compartilhar)
├── local.properties.example       ← modelo sem segredos
├── build.gradle.kts / settings.gradle.kts / gradle.properties
└── app/
    ├── build.gradle.kts           ← lê daikin.devices do local.properties e vira BuildConfig.DAIKIN_DEVICES
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── res/               ← ícone (logo Daikin sobre branco), nome "Ar-Condicionado"
        │   └── java/br/com/ricardo/arcondicionado/
        │       ├── DaikinProtocol.kt   ← criptografia, CRC, montagem/leitura dos pacotes
        │       ├── DaikinClient.kt     ← socket TCP na porta 15914, pedidos HTTP montados à mão
        │       ├── Models.kt           ← config dos aparelhos, modos, ventilação, estado, comandos
        │       ├── Network.kt          ← força uso da Wi-Fi + descoberta mDNS
        │       ├── AcViewModel.kt      ← estado da tela, busca dos aparelhos, polling, envio de comandos
        │       ├── MainActivity.kt     ← Activity + navegação (SwipeDismissableNavHost)
        │       ├── cloud/              ← nuvem Daikin: Srp.kt (login Cognito), SigV4.kt, Mqtt.kt, SecureStore.kt, DaikinCloud.kt
        │       └── ui/
        │           ├── Theme.kt        ← paleta "Minimalista Premium Dark"
        │           ├── Icons.kt        ← ícones desenhados em Canvas (floco, gota, ventilador, sol...)
        │           ├── Components.kt   ← RoundCanvas, rotaryStepper (aro), cabeçalho, arco, botão de energia...
        │           └── Screens.kt      ← tela principal (pager), ajustes, ajuste por toque, listas
        └── test/.../DaikinProtocolTest.kt  ← 11 testes de unidade (sem rede, sem aparelho)

Pacote da UI: `br.com.ricardo.arcondicionado.ui`.
```

Stack: Kotlin 2.0.21, AGP 8.7.0, Gradle 8.9 (wrapper), minSdk 30, targetSdk 34, Compose for Wear OS 1.4.0 (`compose-material`, `compose-foundation`, `compose-navigation`), coroutines. Sem bibliotecas de rede ou cripto externas: só `java.net.Socket` e `javax.crypto`.

## 4. Como o protocolo funciona

### 4.1 Transporte
- **TCP na porta 15914** do aparelho. Cada pedido abre uma conexão nova.
- O conteúdo imita HTTP/1.1, mas é montado à mão (a biblioteca oficial faz igual). O aparelho responde `HTTP/1.1 200 OK` com cabeçalhos às vezes indentados por tabs, `Content-Length` e `Connection: Closed`.
- O corpo da resposta e o do comando são **Base64**.

### 4.2 Pedidos

| Pedido | Texto enviado |
|---|---|
| Ler estado | `GET /acstatus HTTP/1.1\r\nhost: <ip>\r\n\r\n` |
| Ler capacidades | `GET /device HTTP/1.1\r\nhost: <ip>\r\n\r\n` |
| Enviar comando | `POST /acstatus HTTP/1.1\r\nHost: <ip>\r\nContent-Length: <n>\r\n\r\n<base64>` |

### 4.3 Criptografia e formato dos pacotes
- **Chave ("Device Key")**: texto Base64 de 16 bytes (AES-128). O usuário pega no app Daikin Smart AC: **Menu → Integrações → Home Assistant**. É uma chave por aparelho.
- **Cifra**: AES em modo **CFB com realimentação de 128 bits**, sem padding. Em `DaikinProtocol.cfb()` ela é implementada sobre `AES/ECB/NoPadding`, que existe em qualquer Android. Um teste confirma que o resultado é igual ao `AES/CFB/NoPadding` da JVM.
- **CRC**: CRC-16 com tabela CCITT (polinômio 0x1021), início 0xFFFF e XOR final 0xFFFF (equivale ao CRC-16/GENIBUS). Vai no fim do pacote em **little-endian** (byte baixo primeiro).

Comando (relógio → aparelho):
```
base64( IV[16 bytes aleatórios] + AES-CFB(json + "BZ") + CRC16[2] )
```
O sufixo `"BZ"` é colado no fim do texto JSON antes de cifrar (constante `COMMAND_SUFFIX` da integração oficial).

Resposta (aparelho → relógio):
```
base64( IV[16] + 1 byte extra + AES-CFB(json) + CRC16[2] )
```
O byte na posição 16 é **pulado**: o texto cifrado vai do índice 17 até `tamanho - 2`. O CRC cobre tudo menos os 2 últimos bytes.

Se a chave estiver errada, o JSON decifrado sai como lixo e o app mostra "Chave não confere com o aparelho".

### 4.4 Formato dos dados

Resposta de `/acstatus` (exemplo real, aparelho só frio):
```json
{"port1":{"power":1,"mode":3,"temperature":24.0,"fan":7,"h_swing":0,"v_swing":1,
 "coanda":0,"econo":0,"powerchill":0,"good_sleep":0,"streamer":0,"out_quite":0,
 "on_timer_set":0,"on_timer_value":0,"off_timer_set":0,"off_timer_value":0,
 "sensors":{"room_temp":25.0,"out_temp":31.0},"rst_r":1,"fw_ver":"p1.0.4.1"},"idu":1}
```

Resposta de `/device`:
```json
{"eepid":"02B8","mic":"FFFF","heat":0,"v_sw":1,"v_bld":0,"h_sw":0,"apn":"DAIKIN:XXXXXXXXXXXX"}
```
`heat: 0` = modelo só frio (o app esconde o modo Quente). `apn` é o identificador único do aparelho.

Códigos:

| Campo | Valores |
|---|---|
| `power` | 0 desligado, 1 ligado |
| `mode` | 3 Frio, 2 Seco, 6 Ventilar, 1 Automático, 4 Quente (0 e 7 são tratados como Automático) |
| `fan` | 17 Automático, 18 Silencioso, 3 / 4 / 5 / 6 / 7 = velocidades 1 a 5 |
| `temperature` | número em °C (o app arredonda para inteiro) |
| `v_swing`, `h_swing` | 0/1. Oscilação vertical/horizontal: botão ↕ (e ↔ se `/device` trouxer `h_sw: 1`) à esquerda do ícone do modo, no topo; ciano = ligada |
| `econo` | 0/1. Modo eco: folha à direita do ícone do modo, no topo; verde = ligado. Só com o aparelho ligado (igual à integração oficial) |
| `coanda`, `powerchill` | 0/1. Existem no protocolo, mas **o app ainda não usa** |

Comandos enviados (sempre dentro de `{"port1": {...}}`):

| Ação | JSON |
|---|---|
| Ligar / desligar | `{"port1":{"power":1}}` / `{"port1":{"power":0}}` |
| Modo | `{"port1":{"mode":3,"power":1}}` (no Seco também vai `"fan":17`) |
| Temperatura | `{"port1":{"temperature":23}}` |
| Ventilação | `{"port1":{"fan":5}}` |
| Oscilação | `{"port1":{"v_swing":1}}` / `{"port1":{"h_swing":1}}` |
| Eco | ligar `{"port1":{"econo":1}}`, desligar `{"port1":{"powerchill":0,"econo":0}}` (presets ECO/NONE da integração oficial) |

A resposta de um comando traz o estado completo novo, e o app usa esse estado para atualizar a tela. Campos ausentes mantêm o valor anterior (`AcStatus.fromJson(json, previous)`).

### 4.5 Rede no relógio (importante)
- O Galaxy Watch costuma usar a internet do **celular via Bluetooth**, e por esse caminho a rede local de casa fica inacessível. Por isso `WifiNetwork` chama `ConnectivityManager.requestNetwork(TRANSPORT_WIFI)` e abre os sockets com `network.socketFactory`. Não troque por `Socket()` puro.
- Descoberta: `NsdManager` procura o serviço `_iota._tcp` por 5 s e resolve os resultados **um por vez** (versões antigas recusam resoluções simultâneas). Cada IP achado é testado com a chave de cada aparelho ainda não localizado: se `/device` decifrar, é ele.
- O IP que funcionou fica salvo em `SharedPreferences` (`aparelhos`, chave `ip_<índice>`).
- Depois de 3 leituras falhas seguidas, o app considera o aparelho perdido e procura de novo.

### 4.6 Fluxo do `AcViewModel`
1. `onStart` da Activity → `setVisible(true)` → espera a Wi-Fi (até 8 s) → `locate()` → laço `refreshAll()` a cada 10 s.
2. `onStop` → cancela o laço.
3. Comandos são **otimistas**: a tela muda na hora e o comando sai em seguida. Se falhar, aparece "Não foi possível enviar o comando" (`commandError`) e a próxima leitura mostra o estado real.
4. Depois de um comando, o polling daquele aparelho espera 4 s (`SETTLE_MS`), porque logo em seguida o aparelho pode devolver o estado antigo.

### 4.8 Nuvem (fora de casa)
API **não oficial** do app "Daikin Smart AC" (descoberta pelos projetos `cesarhmatias/DaikinAC-menubar`, `crossworth/daikin`, `ripventura/daikin-brazil-homekit`). Pode mudar sem aviso.
1. **Login**: AWS Cognito `us-east-1_s6T1EfUgP`, fluxo `USER_SRP_AUTH` (SRP-6a 3072 bits em `cloud/Srp.kt`; a senha nunca sai do relógio). Cliente `2tl54…` (sem segredo); se falhar, tenta `2ut21…` (com SECRET_HASH). Renova com `REFRESH_TOKEN_AUTH`; se o refresh vencer, entra de novo com a senha guardada.
2. **Aparelhos**: `POST https://dmb.iotalabs.co.in/devices/thinginfo/managething` com `Authorization: <IdToken>` e `{"request_type":"GET_THING_INFO","user_name":<sub>,"access_token":...}`. Cada aparelho tem `thing_id` e `thing_metadata.thing_secret_key` (= a mesma chave do local.properties; é assim que o app casa os dois).
3. **Credenciais AWS**: Cognito Identity `GetId` + `GetCredentialsForIdentity` com `Logins = {"cognito-idp.us-east-1.amazonaws.com/us-east-1_s6T1EfUgP": IdToken}`.
4. **MQTT** 3.1.1 por WebSocket (`wss://a2zl28lcjjddi3-ats.iot.us-east-1.amazonaws.com/mqtt`, subprotocolo `mqtt`, URL assinada SigV4 serviço `iotdevicegateway`, token de sessão depois da assinatura). Cliente mínimo em `cloud/Mqtt.kt` sobre OkHttp.
5. **Shadow**: `$aws/things/<thing_id>/shadow/get` (resposta em `get/accepted`, `state.reported` = `{"port1":{...}, "connected", "ac_unit_type"}`, mesmo formato do local) e `.../shadow/update` com `{"state":{"desired":{"port1":{...},"src":5}}}`. Pedido e resposta casam pelo `clientToken`.
- O `AcViewModel` tenta Wi-Fi local e nuvem em paralelo; o local tem prioridade (`DeviceUi.viaCloud`). Pela nuvem a resposta do comando não traz o estado: a tela fica otimista e a leitura volta 6 s depois (`CLOUD_SETTLE_MS`).
- Login guardado cifrado com chave do Android Keystore (`SecureStore`, prefs `nuvem`). `allowBackup=false`.
- Teste da nuvem em casa: `adb shell setprop log.tag.AcForceCloud DEBUG` faz o app ignorar a Wi-Fi local (desligar a Wi-Fi não serve: o app a religa e a depuração por Wi-Fi cai). Depois: `setprop log.tag.AcForceCloud INFO`.
- Existe também `/energydata/device-kwh-data` (consumo em kWh), ainda não usado.

### 4.7 Interface (redesign)
- **Tela de referência:** Galaxy Watch8 **40 mm** = 438 px a 340 dpi ≈ **206 dp**. `RoundCanvas` desenha numa área fixa de 206 dp e escala para a tela real (no 44 mm cresce proporcionalmente). As posições em `MainLayout` são absolutas nessa área: ao mexer, confira se tudo cabe no círculo.
- **Aro:** no Watch8 o aro digital aparece como `detent_bezel` (ROTARY_ENCODER). Cada clique chega como ±1 × `scaledVerticalScrollFactor` (≈ 136 px). `rotaryStepper` acumula e dá **no máximo 1 passo por evento**, com limiar de 0,5 × fator, e zera ao passar o limiar ou inverter o sentido. Coroas contínuas (frações) também funcionam. Para depurar: `adb shell setprop log.tag.AcRotary DEBUG` e `adb shell input rotaryencoder scroll --axis SCROLL,-1`.
- **Vibração:** `CLOCK_TICK` só quando a temperatura muda de fato (no limite, não vibra). `CONFIRM` no botão de energia.
- **Debounce:** único, no `AcViewModel.changeTemperature` (700 ms), usado pelo aro e pelos botões de toque. `changeTemperature` devolve `true` se o valor mudou.
- **Regras na UI:** a UI só lê `AcStatus.canAdjustTemperature` e `AcMode.tempRange`; não duplique regra de negócio nos Composables.
- **Visual atual (referência enviada pelo usuário):** fundo preto puro; só o ícone do modo no topo; arco fino (azul escuro → azul claro) com marcador em anel; temperatura grande com "°"; legenda com o nome do modo; linha "termômetro 25° · botão de energia (só o símbolo, com brilho verde) · sol 31°"; modo e ventilação em texto discreto ("Frio • 5"), ventilação fica azul quando o aro controla a velocidade.
- **Estados de conexão:** `DeviceUi.connection(searching)` → CONNECTING / CONNECTED / UNSTABLE / OFFLINE. Sem cabeçalho: a legenda sob a temperatura mostra "Conectando…/Reconectando…/Sem conexão" (e "Desligado") no lugar do nome do modo.

## 5. Configuração

`local.properties` (na raiz, **fora do git**):
```properties
sdk.dir=C\:\\Users\\<usuario>\\android-tools\\sdk
# nome|chave|IP  (IP opcional). Vários: separar com ;
daikin.devices=Sala|<chave base64>|192.168.0.10;Quarto|<chave base64>|
```
As chaves vão para dentro do APK (`BuildConfig.DAIKIN_DEVICES`) na hora de compilar. Mudou o arquivo? **Recompile e reinstale.**

## 6. Compilar, testar e instalar (Windows / PowerShell)

Ferramentas já instaladas nesta máquina:
- JDK 17: `C:\Users\Ricardo\android-tools\jdk17`
- Android SDK: `C:\Users\Ricardo\android-tools\sdk`
- adb: `C:\Users\Ricardo\AppData\Local\Android\platform-tools\adb.exe` (não está no PATH)

```powershell
$env:JAVA_HOME="C:\Users\Ricardo\android-tools\jdk17"
$env:ANDROID_HOME="C:\Users\Ricardo\android-tools\sdk"
.\gradlew.bat testReleaseUnitTest assembleRelease
# APK: app\build\outputs\apk\release\app-release.apk
```

Conectar o relógio por Wi-Fi (o usuário ativa no relógio **Opções do desenvolvedor → Depuração ADB** e **Depuração por Wi-Fi**):
```powershell
$adb="C:\Users\Ricardo\AppData\Local\Android\platform-tools\adb.exe"
& $adb mdns services                      # mostra _adb-tls-pairing e _adb-tls-connect com IP:porta
& $adb pair <IP>:<porta de pareamento> <código de 6 dígitos>
& $adb connect <IP>:<porta de conexão>
& $adb -s <IP>:<porta> install -r app\build\outputs\apk\release\app-release.apk
```
Cuidados:
- Se a tela do relógio apagar, a Wi-Fi pode dormir e o `adb` cai. Peça para o usuário manter a tela acesa.
- Se o `connect` for recusado, gere um código de pareamento novo.
- Para ver a tela: `adb exec-out screencap -p > tela.png`.

Teste rápido no PC, sem o relógio: dá para ler o aparelho com um script que abre TCP na porta 15914, manda `GET /acstatus` e decifra como na seção 4.3.

## 7. Regras para a IA

1. **Nunca envie comandos ao ar-condicionado (POST) sem o usuário pedir.** É um aparelho real na casa dele. Ler (`GET /acstatus`, `GET /device`) não muda nada e é seguro.
2. **Nunca coloque as chaves dos aparelhos** em arquivos versionados, logs, mensagens ou neste arquivo. Elas ficam só no `local.properties`.
3. **Ao compartilhar o projeto, não inclua** `local.properties`, `app/build/`, `.gradle/` nem `.kotlin/`. O APK e o `BuildConfig` gerado contêm as chaves.
4. O ícone do app é a logo da Daikin (`res/drawable-nodpi/ic_launcher_foreground.png`, fundo branco), a pedido do usuário e só para uso pessoal no relógio dele. Não publique nem distribua o APK com essa logo.
5. Mantenha os testes passando (`testReleaseUnitTest`). Mudou o protocolo? Escreva um teste que não dependa do aparelho.
6. Os textos da interface são em **português do Brasil**.
7. **Nuvem**: nunca peça, leia, registre em log nem envie a outro lugar a senha ou os tokens da conta Daikin do usuário. Ele digita a senha no próprio relógio. A regra 1 vale também para comandos pela nuvem (`shadow/update`).

## 8. Ideias de evolução (ainda não feitas)

- Preset Turbo (`powerchill`). Na integração oficial, o Turbo bloqueia mudanças de temperatura e de ventilação.
- Timer de ligar/desligar (`on_timer_*`, `off_timer_*`).
- **Tile** do Wear OS (atalho na lateral do mostrador) e **complicação** com a temperatura.
- Configurar aparelhos e chaves pelo próprio relógio, sem recompilar.

## 9. Referências

- Biblioteca oficial do protocolo: https://github.com/daikin-br/pyiotdevice (arquivos `crypto_utils.py`, `send_ac_command.py`, `get_thing_info.py`, `device_utils.py`)
- Integração do Home Assistant: https://github.com/daikin-br/ha-custom-integration (`custom_components/daikin_br/`: `climate.py`, `const.py`, `config_flow.py`)
- Documentação no Home Assistant (PR): https://github.com/home-assistant/home-assistant.io/pull/38064
