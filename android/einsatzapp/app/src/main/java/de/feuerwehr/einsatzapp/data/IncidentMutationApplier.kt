package de.feuerwehr.einsatzapp.data

object IncidentMutationApplier {

    fun applyAll(detail: IncidentDetailResponse, mutations: List<OfflineMutation>): IncidentDetailResponse {
        return mutations.fold(detail) { current, mutation -> apply(current, mutation) }
    }

    fun apply(detail: IncidentDetailResponse, mutation: OfflineMutation): IncidentDetailResponse {
        return when (mutation.type) {
            TYPE_ASSIGN -> assign(detail, mutation.personId ?: return detail, mutation.vehicleId ?: return detail)
            TYPE_UNASSIGN -> unassign(detail, mutation.personId ?: return detail)
            TYPE_ROLE -> setRole(detail, mutation.personId ?: return detail, mutation.role)
            TYPE_PA -> setPa(detail, mutation.personId ?: return detail, mutation.enabled == true)
            TYPE_CSA -> setCsa(detail, mutation.personId ?: return detail, mutation.enabled == true)
            TYPE_HIDE -> hide(detail, mutation.personId ?: return detail)
            TYPE_UNHIDE -> unhide(detail, mutation.personId ?: return detail)
            TYPE_RUECKMELDUNG -> addRueckmeldung(detail, mutation.text.orEmpty(), mutation.createdAt)
            TYPE_KURZBERICHT -> detail.copy(kurzbericht = mutation.text.orEmpty())
            TYPE_PHOTO_ADD -> addPhoto(detail, mutation)
            TYPE_PHOTO_DELETE -> detail.copy(photos = detail.photos.filterNot { it.id == mutation.photoId })
            else -> detail
        }
    }

    private fun assign(detail: IncidentDetailResponse, personId: Long, vehicleId: Long): IncidentDetailResponse {
        val vehicleName = detail.vehicles.firstOrNull { it.vehicleId == vehicleId }?.name
        val existing = detail.responses.firstOrNull { it.personId == personId }
        val roster = detail.roster.firstOrNull { it.personId == personId }
        val updated = (existing ?: PersonHitDto(
            personId = personId,
            name = roster?.name ?: "Person",
            statusLabel = roster?.hint ?: "manuell",
            paEligible = roster?.paEligible == true,
            csaEligible = roster?.csaEligible == true,
        )).copy(
            vehicleId = vehicleId,
            vehicleName = vehicleName,
            vehicleRole = if (existing?.vehicleId == vehicleId) existing.vehicleRole else null,
        )
        val responses = detail.responses.filterNot { it.personId == personId } + updated
        return detail.copy(
            responses = responses,
            hiddenPersons = detail.hiddenPersons.filterNot { it.personId == personId },
        )
    }

    private fun unassign(detail: IncidentDetailResponse, personId: Long): IncidentDetailResponse {
        return detail.copy(
            responses = detail.responses.map { person ->
                if (person.personId == personId) {
                    person.copy(vehicleId = null, vehicleName = null, vehicleRole = null, usesPa = false, usesCsa = false)
                } else {
                    person
                }
            },
        )
    }

    private fun setRole(detail: IncidentDetailResponse, personId: Long, role: String?): IncidentDetailResponse {
        return detail.copy(
            responses = detail.responses.map { person ->
                if (person.personId == personId) person.copy(vehicleRole = role) else person
            },
        )
    }

    private fun setPa(detail: IncidentDetailResponse, personId: Long, enabled: Boolean): IncidentDetailResponse {
        return detail.copy(
            responses = detail.responses.map { person ->
                if (person.personId == personId) person.copy(usesPa = enabled) else person
            },
        )
    }

    private fun setCsa(detail: IncidentDetailResponse, personId: Long, enabled: Boolean): IncidentDetailResponse {
        return detail.copy(
            responses = detail.responses.map { person ->
                if (person.personId == personId) person.copy(usesCsa = enabled) else person
            },
        )
    }

    private fun hide(detail: IncidentDetailResponse, personId: Long): IncidentDetailResponse {
        val name = detail.responses.firstOrNull { it.personId == personId }?.name
            ?: detail.roster.firstOrNull { it.personId == personId }?.name
            ?: "Person"
        return detail.copy(
            responses = detail.responses.filterNot { it.personId == personId },
            roster = detail.roster.filterNot { it.personId == personId },
            hiddenPersons = detail.hiddenPersons.filterNot { it.personId == personId } + HiddenPersonDto(personId, name),
        )
    }

    private fun unhide(detail: IncidentDetailResponse, personId: Long): IncidentDetailResponse {
        val hidden = detail.hiddenPersons.firstOrNull { it.personId == personId } ?: return detail
        val roster = if (detail.roster.any { it.personId == personId }) {
            detail.roster
        } else {
            detail.roster + RosterPersonDto(personId, hidden.name, "ohne Rückmeldung")
        }
        val responses = if (detail.responses.any { it.personId == personId }) {
            detail.responses
        } else {
            detail.responses + PersonHitDto(personId, hidden.name, "ohne Rückmeldung")
        }
        return detail.copy(
            hiddenPersons = detail.hiddenPersons.filterNot { it.personId == personId },
            roster = roster,
            responses = responses,
        )
    }

    private fun addRueckmeldung(detail: IncidentDetailResponse, text: String, createdAt: Long): IncidentDetailResponse {
        if (text.isBlank()) {
            return detail
        }
        val row = RueckmeldungDto(
            id = -createdAt,
            time = "jetzt",
            text = text,
            vehicleLabel = detail.defaultVehicleName,
        )
        return detail.copy(rueckmeldungen = detail.rueckmeldungen + row)
    }

    private fun addPhoto(detail: IncidentDetailResponse, mutation: OfflineMutation): IncidentDetailResponse {
        val localId = mutation.photoId ?: -mutation.createdAt
        if (detail.photos.any { it.id == localId }) {
            return detail
        }
        return detail.copy(photos = detail.photos + PhotoDto(localId, mutation.photoName ?: "Bild"))
    }

    const val TYPE_ASSIGN = "assign"
    const val TYPE_UNASSIGN = "unassign"
    const val TYPE_ROLE = "role"
    const val TYPE_PA = "pa"
    const val TYPE_CSA = "csa"
    const val TYPE_HIDE = "hide"
    const val TYPE_UNHIDE = "unhide"
    const val TYPE_RUECKMELDUNG = "rueckmeldung"
    const val TYPE_KURZBERICHT = "kurzbericht"
    const val TYPE_PHOTO_ADD = "photo_add"
    const val TYPE_PHOTO_DELETE = "photo_delete"
}
