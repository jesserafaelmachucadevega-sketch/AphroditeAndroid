package com.aphrodite.feature.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.database.dao.ContactDao
import com.aphrodite.core.database.entity.ContactEntity
import com.aphrodite.core.datastore.PreferencesRepository
import com.aphrodite.core.security.SecretStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class ContactDraft(
    val id: String? = null,
    val displayName: String = "",
    val email: String = "",
    val phone: String = "",
    val organization: String = "",
    val title: String = "",
    val notes: String = "",
) {
    val isNew: Boolean get() = id == null
}

data class CardDavDraft(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val hasStoredPassword: Boolean = false,
)

data class ContactsUiState(
    val contacts: List<ContactEntity> = emptyList(),
    val query: String = "",
    val draft: ContactDraft? = null,
    val cardDavUrl: String = "",
    val cardDavUsername: String = "",
    val cardDavDraft: CardDavDraft? = null,
    val syncing: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
) {
    val visible: List<ContactEntity>
        get() = if (query.isBlank()) {
            contacts
        } else {
            contacts.filter {
                it.displayName.contains(query, ignoreCase = true) ||
                    it.email?.contains(query, ignoreCase = true) == true ||
                    it.organization?.contains(query, ignoreCase = true) == true
            }
        }

    val hasCardDav: Boolean get() = cardDavUrl.isNotBlank() && cardDavUsername.isNotBlank()
}

/**
 * Contacts with local storage and direct two-way CardDAV sync.
 */
@HiltViewModel
class ContactsViewModel @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val dao: ContactDao,
    private val cardDav: CardDavClient,
    private val preferences: PreferencesRepository,
    private val secretStore: SecretStore,
) : ViewModel() {

    fun importVcf(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                } ?: error("Could not read .vcf file.")
                val cards = VCardCodec.parseCards(raw)
                val now = System.currentTimeMillis()
                cards.forEach { card ->
                    val existing = dao.getByUid(card.uid)
                    dao.upsert(
                        ContactEntity(
                            id = existing?.id ?: UUID.randomUUID().toString(),
                            uid = card.uid,
                            displayName = card.displayName,
                            email = card.email,
                            phone = card.phone,
                            organization = card.organization,
                            title = card.title,
                            notes = card.notes,
                            syncPending = _state.value.hasCardDav,
                            createdAt = existing?.createdAt ?: now,
                            updatedAt = now,
                        ),
                    )
                }
                cards.size
            }.onSuccess { count ->
                _state.update { it.copy(notice = "Imported $count contact(s) from vCard.", error = null) }
            }.onFailure { err ->
                _state.update { it.copy(error = err.message ?: "vCard import failed.") }
            }
        }
    }

    fun exportVcf(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val contacts = _state.value.contacts
                val vcf = contacts.joinToString("") { VCardCodec.serialize(it) }
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(vcf.toByteArray(Charsets.UTF_8))
                } ?: error("Could not write .vcf file.")
                contacts.size
            }.onSuccess { count ->
                _state.update { it.copy(notice = "Exported $count contact(s) to .vcf.", error = null) }
            }.onFailure { err ->
                _state.update { it.copy(error = err.message ?: "vCard export failed.") }
            }
        }
    }

    private val _state = MutableStateFlow(ContactsUiState())
    val state: StateFlow<ContactsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            dao.observeAll().collect { contacts -> _state.update { it.copy(contacts = contacts) } }
        }
        viewModelScope.launch {
            preferences.preferences.collect { prefs ->
                _state.update {
                    it.copy(
                        cardDavUrl = prefs.cardDavUrl,
                        cardDavUsername = prefs.cardDavUsername,
                    )
                }
            }
        }
    }

    fun onQueryChange(value: String) = _state.update { it.copy(query = value) }

    fun startAdd() = _state.update {
        it.copy(draft = ContactDraft(), cardDavDraft = null, error = null)
    }

    fun startEdit(contactId: String) {
        viewModelScope.launch {
            val contact = dao.getById(contactId) ?: return@launch
            _state.update {
                it.copy(
                    draft = ContactDraft(
                        id = contact.id,
                        displayName = contact.displayName,
                        email = contact.email.orEmpty(),
                        phone = contact.phone.orEmpty(),
                        organization = contact.organization.orEmpty(),
                        title = contact.title.orEmpty(),
                        notes = contact.notes.orEmpty(),
                    ),
                    cardDavDraft = null,
                    error = null,
                )
            }
        }
    }

    fun onDraftChange(draft: ContactDraft) = _state.update { it.copy(draft = draft) }

    fun cancelEdit() = _state.update { it.copy(draft = null) }

    fun save() {
        val draft = _state.value.draft ?: return
        if (draft.displayName.isBlank()) {
            _state.update { it.copy(error = "A contact needs a name.") }
            return
        }
        viewModelScope.launch {
            val existing = draft.id?.let { dao.getById(it) }
            val now = System.currentTimeMillis()
            val shouldSync = existing?.remoteHref != null || _state.value.hasCardDav
            dao.upsert(
                ContactEntity(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    uid = existing?.uid ?: UUID.randomUUID().toString(),
                    displayName = draft.displayName.trim(),
                    email = draft.email.trim().ifBlank { null },
                    phone = draft.phone.trim().ifBlank { null },
                    organization = draft.organization.trim().ifBlank { null },
                    title = draft.title.trim().ifBlank { null },
                    notes = draft.notes.trim().ifBlank { null },
                    emailsJson = existing?.emailsJson,
                    phonesJson = existing?.phonesJson,
                    remoteHref = existing?.remoteHref,
                    remoteEtag = existing?.remoteEtag,
                    syncPending = shouldSync,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
            _state.update { it.copy(draft = null) }
        }
    }

    fun delete(contactId: String) {
        viewModelScope.launch {
            val existing = dao.getById(contactId)
            dao.delete(contactId)
            if (_state.value.draft?.id == contactId) _state.update { it.copy(draft = null) }
            if (existing?.remoteHref != null && _state.value.hasCardDav) {
                val pw = secretStore.get(CARDDAV_PASSWORD_REF)
                if (!pw.isNullOrBlank()) {
                    cardDav.deleteContact(existing.remoteHref!!, _state.value.cardDavUsername, pw)
                }
            }
        }
    }

    // ── CardDAV sync ─────────────────────────────────────────────────────────

    fun openCardDavSettings() {
        viewModelScope.launch {
            val hasPw = secretStore.contains(CARDDAV_PASSWORD_REF)
            _state.update {
                it.copy(
                    draft = null,
                    cardDavDraft = CardDavDraft(
                        serverUrl = it.cardDavUrl,
                        username = it.cardDavUsername,
                        hasStoredPassword = hasPw,
                    ),
                    error = null,
                    notice = null,
                )
            }
        }
    }

    fun onCardDavDraftChange(draft: CardDavDraft) = _state.update { it.copy(cardDavDraft = draft) }

    fun cancelCardDavSettings() = _state.update { it.copy(cardDavDraft = null) }

    fun saveCardDavAndSync() {
        val draft = _state.value.cardDavDraft ?: return
        if (draft.serverUrl.isBlank() || draft.username.isBlank()) {
            _state.update { it.copy(error = "CardDAV URL and username are required.") }
            return
        }
        if (!draft.hasStoredPassword && draft.password.isBlank()) {
            _state.update { it.copy(error = "Enter your CardDAV password or app password.") }
            return
        }
        viewModelScope.launch {
            preferences.setCardDavConfig(draft.serverUrl, draft.username)
            if (draft.password.isNotBlank()) {
                secretStore.put(CARDDAV_PASSWORD_REF, draft.password)
            }
            _state.update { it.copy(cardDavDraft = null, notice = "CardDAV saved. Syncing…", error = null) }
            syncCardDav()
        }
    }

    fun clearCardDav() {
        viewModelScope.launch {
            preferences.setCardDavConfig("", "")
            preferences.setCardDavLastSyncAt(null)
            secretStore.remove(CARDDAV_PASSWORD_REF)
            _state.update { it.copy(cardDavDraft = null, notice = "CardDAV sync disconnected.") }
        }
    }

    fun syncCardDav() {
        val snapshot = _state.value
        if (!snapshot.hasCardDav) {
            openCardDavSettings()
            return
        }
        viewModelScope.launch {
            val password = secretStore.get(CARDDAV_PASSWORD_REF)
            if (password.isNullOrBlank()) {
                _state.update { it.copy(error = "No CardDAV password stored. Open CardDAV settings.") }
                return@launch
            }

            _state.update { it.copy(syncing = true, error = null) }
            val booksResult = cardDav.discoverAddressBooks(snapshot.cardDavUrl, snapshot.cardDavUsername, password)
            if (booksResult.isFailure) {
                _state.update {
                    it.copy(
                        syncing = false,
                        error = booksResult.exceptionOrNull()?.message ?: "CardDAV discovery failed.",
                    )
                }
                return@launch
            }

            val books = booksResult.getOrDefault(emptyList())
            val primaryBook = books.firstOrNull() ?: snapshot.cardDavUrl
            var pushed = 0
            var pulled = 0
            val errors = mutableListOf<String>()

            // Push local pending contacts.
            val pending = dao.pendingSync()
            for (local in pending) {
                cardDav.putContact(primaryBook, snapshot.cardDavUsername, password, local)
                    .onSuccess { (href, etag) ->
                        dao.upsert(
                            local.copy(
                                remoteHref = href,
                                remoteEtag = etag,
                                syncPending = false,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                        pushed++
                    }
                    .onFailure { errors += it.message ?: "Push failed" }
            }

            // Pull remote vCards from every discovered address book.
            val now = System.currentTimeMillis()
            for (book in books) {
                cardDav.fetchContacts(book, snapshot.cardDavUsername, password)
                    .onSuccess { remoteCards ->
                        for (remote in remoteCards) {
                            val parsedList = VCardCodec.parseCards(remote.vcfData)
                            for (parsed in parsedList) {
                                val existing = dao.getByUid(parsed.uid)
                                dao.upsert(
                                    ContactEntity(
                                        id = existing?.id ?: UUID.randomUUID().toString(),
                                        uid = parsed.uid,
                                        displayName = parsed.displayName,
                                        email = parsed.email,
                                        phone = parsed.phone,
                                        organization = parsed.organization,
                                        title = parsed.title,
                                        notes = parsed.notes,
                                        emailsJson = existing?.emailsJson,
                                        phonesJson = existing?.phonesJson,
                                        remoteHref = remote.href,
                                        remoteEtag = remote.etag,
                                        syncPending = false,
                                        createdAt = existing?.createdAt ?: now,
                                        updatedAt = now,
                                    ),
                                )
                                pulled++
                            }
                        }
                    }
                    .onFailure { errors += it.message ?: "Pull failed" }
            }

            preferences.setCardDavLastSyncAt(now)
            _state.update {
                it.copy(
                    syncing = false,
                    notice = "CardDAV synced: pulled $pulled, pushed $pushed.",
                    error = errors.takeIf { e -> e.isNotEmpty() }?.joinToString("; "),
                )
            }
        }
    }

    fun dismissError() = _state.update { it.copy(error = null, notice = null) }

    private companion object {
        const val CARDDAV_PASSWORD_REF = "carddav:password"
    }
}
