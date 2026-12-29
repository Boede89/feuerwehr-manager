package de.feuerwehr.einsatzapp.data

class SessionRevokedException(
    message: String = "Dieses Gerät wurde abgemeldet.",
) : SessionExpiredException(message)
