# ArmaTuHandroll

Aplicación Android del proyecto **ArmaTuHandroll**.

## Nota sobre íconos de la app

Los íconos de launcher personalizados ya están integrados en el repositorio (mipmaps y recursos XML relacionados).

- No regenerarlos manualmente salvo que sea estrictamente necesario.
- Si se actualizan, hacerlo desde Android Studio (Image Asset) y validar todas las densidades antes de commitear.

## Pago por transferencia y comprobante por WhatsApp

Los pedidos nuevos se guardan antes de que el cliente vea los datos para pagar.
Desde **Mis pedidos**, puede abrir WhatsApp, adjuntar el comprobante al mensaje con
su número de pedido y enviarlo al negocio. En el panel, un administrador comprueba
que llegó el mensaje y que aparece el abono del monto exacto en el banco. Registra
el número de operación y confirma para pasar a **En preparación**. Cada referencia
bancaria se puede usar en un solo pedido. Un pedido sin abono puede seguir **En
revisión** o rechazarse por **No se recibió la transferencia**.

Antes de publicar la nueva versión de Apps Script:

1. En **Propiedades de la secuencia de comandos**, configura `TRANSFER_BANK`,
   `TRANSFER_ACCOUNT_TYPE`, `TRANSFER_ACCOUNT_NUMBER`, `TRANSFER_HOLDER` y
   `TRANSFER_HOLDER_RUT` con los datos que se mostrarán a tus clientes.
   `TRANSFER_EMAIL` es opcional. Guarda estos valores en Apps Script. Agrega
   `ORDERS_SPREADSHEET_ID` con el ID de la hoja de ese entorno, el texto entre
   `/d/` y `/edit` en la URL de Google Sheets. Para pruebas, usa el ID de la
   hoja de prueba.
2. En **Hoja 1**, reserva L para checkout_flow, M para checkout_fingerprint y
   N para pending_notifications y O para notification_key_hash. Conserva las filas
   existentes y comprueba que O esté libre antes de publicar. En **PAYMENTS**,
   reserva H para bank_reference. No rellenes claves de pedidos anteriores.
3. Prueba con una hoja e implementación separadas y datos de prueba. Para dirigir
   Android Studio al servicio de prueba, agrega `armaTestAppsScriptUrl` con su URL
   `/exec` en tu `gradle.properties` local de usuario. Solo afecta a compilaciones
   de depuración. Verifica
   el mensaje de WhatsApp, el rechazo por falta de abono y que solo se inicia la
   preparación con comprobante, monto correcto y referencia sin reutilizar.
   Publica el backend y la nueva app de forma coordinada. Los cambios en GitHub
   por sí solos no actualizan el Apps Script que usa la app instalada.

El catálogo base se mantiene en `DEFAULT_MENU_` de `apps-script/Code.gs`.
Gradle lo incluye en la aplicación para cuando no se pueda consultar el menú.
En **Productos** se guardan precios y disponibilidad en la propiedad
`STORE_MENU` de cada entorno. El servidor vuelve a calcular el precio y
solicita otra confirmación si cambió. Si el envío quedó sin respuesta, el
cliente puede volver al inicio y retomar el mismo pedido. Los reintentos
conservan la cantidad y el precio originales de una venta ya registrada.

### Operación del local

- El panel consulta los pedidos cada diez segundos mientras está abierto.
  El primer listado sirve como referencia. Los pedidos nuevos hacen sonar
  el aviso del dispositivo si está habilitado en **Configuración**.
- **Pausar pedidos** mantiene el seguimiento de pedidos existentes. El horario
  diario se interpreta en la zona horaria de la hoja de cálculo y permite
  cruzar medianoche. Los dos campos vacíos dejan el horario libre.
  La espera suma cinco minutos por unidad en preparación o aceptada.
- **Caja** permite registrar el cierre del día y crea la hoja
  `CIERRES_CAJA` en el primer cierre. Si hay pagos posteriores se puede
  guardar otro cierre y se conserva el anterior. Cerrar la caja y pausar
  pedidos son acciones independientes.
- **Ventas** y **Reportes** muestran pagos confirmados por día, semana desde
  el lunes o mes calendario. **Guardar en Excel** crea un archivo .xlsx con
  resumen y detalle. El conteo por producto usa las líneas con nombre y
  cantidad de los pedidos. Las descripciones antiguas sin ese formato
  pueden quedar fuera del conteo de unidades.
- En **Configuración** se pueden agregar y revocar equipos y editar la cuenta.
  El servidor exige sesión vigente y vuelve a comprobar el PIN. No permite
  cambiar la cuenta mientras haya pedidos por transferencia en revisión.
  El primer equipo se registra en `ADMIN_DEVICES` con ID de instalación en
  A, nombre en B y activo en C. Para imprimir una comanda, abre un pedido
  pagado en preparación o listo y elige la impresora o la opción PDF de Android.
- Para probar antes de publicar, ejecuta `node apps-script/Code.test.js`
  y `gradlew.bat :app:testDebugUnitTest :app:assembleDebug`. Comprueba en
  el entorno de prueba la creación, el reintento, el pago manual, la entrega,
  los avisos, los totales y el cierre. Actualiza el código de Apps Script
  en una versión de la implementación existente para conservar la URL.

Para instalar la app de prueba junto a la habitual, compila con las propiedades
`-ParmaStandaloneTransferTest=true` y `-ParmaTestAppsScriptUrl=<URL /exec de prueba>`
al ejecutar `gradlew assembleDebug`. El APK se genera en
`app/build/standalone-transfer/outputs/apk/debug/`, con el nombre **Arma Tu Handroll
Pruebas** en el teléfono. Para probar las notificaciones, agrega
`-ParmaTransferTestFirebase=true` y usa un `app/google-services.json` con
el registro Android `com.armatuhandroll.transferpruebas` en el proyecto
Firebase configurado en Apps Script de prueba. Compila para el
emulador con la misma URL de prueba y sin la primera propiedad para conservar
su autorización en `ADMIN_DEVICES`. Para verificar ambos APK, actualiza primero
la implementación de prueba con el `Code.gs` del mismo commit.

### Acceso al panel y avisos

En Apps Script agrega la propiedad `ADMIN_PIN` con un PIN aleatorio de ocho
dígitos para ese entorno. En la hoja `ADMIN_DEVICES` deben seguir activos los
dispositivos autorizados. Una sesión dura ocho horas y cambiar el PIN cierra
las sesiones existentes. Actualiza también la app del administrador cuando
publiques esta versión del backend.

Para habilitar los avisos push, agrega `OrderStatusNotificationTrigger.gs` y
`FirebaseMessagingAuth.gs` al mismo proyecto de Apps Script. Configura
`FIREBASE_SERVICE_ACCOUNT` para el proyecto Firebase de la app y ejecuta
`installOrderNotificationDispatcher` una vez desde el editor. El activador
revisa los avisos pendientes cada minuto. Usa una configuración separada para
los avisos de prueba y de producción.

## Webpay Plus (integración histórica)

El inicio de nuevos pagos Webpay está desactivado. La configuración siguiente se
conserva como referencia para la consulta de transacciones y los retornos históricos.

El backend versionado usa `UrlFetchApp` para crear, consultar y confirmar transacciones contra la API REST de integración de Transbank. El retorno sigue el flujo `Transbank → Cloudflare Worker → Google Apps Script → Android`; las credenciales y el monto nunca proceden de la app.

Antes de publicar manualmente `apps-script/Code.gs`, configurar estas **Script Properties**:

- `TRANSBANK_COMMERCE_CODE`: código de comercio de integración.
- `TRANSBANK_API_KEY`: llave de integración (secreta).
- `TRANSBANK_ENVIRONMENT=integration`: cualquier otro valor bloquea Webpay.
- `WEBPAY_RETURN_URL`: URL HTTPS pública del Cloudflare Worker a la que retorna Transbank.
- `WEBPAY_APP_URL`: URL HTTPS del deployment de Apps Script terminada en `/exec`; se usa exclusivamente para abrir el formulario hacia Webpay.
- `WEBPAY_CALLBACK_SECRET`: secreto aleatorio compartido exclusivamente con el Worker. Debe tener exactamente el mismo valor en ambos servicios y no debe versionarse.

En Cloudflare configurar las variables del Worker sin incluir valores sensibles en Git:

- `APPS_SCRIPT_URL`: la misma URL HTTPS de Apps Script terminada en `/exec`.
- `WEBPAY_CALLBACK_SECRET`: el mismo secreto configurado como Script Property.

Ambas pueden configurarse sin versionar su valor mediante `wrangler secret put
APPS_SCRIPT_URL` y `wrangler secret put WEBPAY_CALLBACK_SECRET` desde
`cloudflare-worker/`.

El Worker admite el retorno de Transbank por GET o POST, reenvía solamente los campos necesarios al Apps Script y ofrece el enlace `armatuhandroll://payment-return` después de procesar el resultado.
Crear manualmente la hoja `WEBPAY_TRANSACTIONS` con esta fila de encabezados (A:K):

```text
transaction_id | order_number | payment_id | buy_order | session_id | token | status | created_at | updated_at | form_url | amount
```

Para migrar una hoja legacy A:J antes de publicar el script, agregar manualmente la
columna K con el encabezado exacto `amount`. No reordenar ni sobrescribir A:J. Las
filas legacy continúan siendo legibles; cuando K está vacío, el backend solo puede
recuperar el monto desde la fila `PAYMENTS` asociada o desde una respuesta Webpay
autorizada y validada. Si ninguna evidencia histórica existe, no reconstruye un
importe usando el monto actual del pedido.

Las transacciones históricas mantienen sus datos en A:G de `PAYMENTS`, con método `webpay`. La nueva columna H se utiliza para la referencia bancaria de las transferencias verificadas.

## Estructura relevante

- `app/src/main/res/drawable`
- `app/src/main/res/mipmap-anydpi-v26`
- `app/src/main/res/mipmap-mdpi`
- `app/src/main/res/mipmap-hdpi`
- `app/src/main/res/mipmap-xhdpi`
- `app/src/main/res/mipmap-xxhdpi`
- `app/src/main/res/mipmap-xxxhdpi`
