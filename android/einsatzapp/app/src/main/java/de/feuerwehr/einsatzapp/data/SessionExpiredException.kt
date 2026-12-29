package de.feuerwehr.einsatzapp.data

open class SessionExpiredException(
    message: String = "Sitzung abgelaufen",
) : IllegalStateException(message)
