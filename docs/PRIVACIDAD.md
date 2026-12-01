# Privacidad y datos personales (Ley 21.719)

PortaAlerta guarda datos de clientes (nombre, teléfono, compañía, notas, recordatorios, ICCID y fotos de chips) **solo en el teléfono** del asesor. No tiene permiso de internet. La base va cifrada (SQLCipher) y las fotos también (AES-256-GCM); las claves viven en el Android Keystore.

## Qué hace la app para cumplir

| Derecho / obligación | Dónde está |
|---|---|
| Informar | Ajustes > Privacidad > **Aviso de privacidad** |
| Acceso / entrega de datos | Ficha del cliente > icono compartir (**Entregar sus datos**) |
| Rectificación | Ficha del cliente > Editar |
| Supresión | Ficha del cliente > Eliminar; Ajustes > **Borrar todos los datos de la app** |
| Retención limitada | Ajustes > Privacidad > **Revisar clientes inactivos** (plazo configurable, 24 meses por defecto) |
| Seguridad | Cifrado de base y fotos, respaldo con contraseña, CSV advertido como no cifrado |

## Procedimiento operativo (lo hace el asesor / la empresa)

1. **Solicitud de un titular** (ver, corregir o borrar): responder dentro del plazo legal. Entregar con *Entregar sus datos*; borrar con *Eliminar* (incluye recordatorios, chips y fotos).
2. **Retención**: una vez al mes, revisar *clientes inactivos* y borrar los que ya no se necesiten.
3. **Cambio o pérdida de teléfono**: restaurar solo con el respaldo cifrado. Si se pierde el teléfono, el cifrado protege los datos; cambiar la contraseña de los respaldos que existan.
4. **Filtración** (respaldo o CSV compartido por error, teléfono robado sin bloqueo): borrar el archivo compartido, avisar al responsable de la empresa, evaluar si hay que notificar a los titulares y a la Agencia, y dejar constancia de fecha, qué datos y qué se hizo.
5. **Archivos CSV**: no van cifrados. Usarlos solo para Excel y borrarlos después.

## Pendiente fuera de la app

- Definir quién es el responsable del tratamiento (la empresa o el asesor) y publicar el aviso con sus datos de contacto.
- Revisar el aviso con asesoría legal antes de usar la app con clientes reales.
