package com.salesassistant.feature.customers

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.data.local.contacts.ContactsDataSource
import com.salesassistant.domain.model.Call
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.CustomerSource
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.Interaction
import com.salesassistant.domain.model.MemoryFact
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.domain.repository.ActionRepository
import com.salesassistant.domain.repository.CallFilter
import com.salesassistant.domain.repository.CallRepository
import com.salesassistant.domain.repository.CustomerRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CustomersViewModel @Inject constructor(private val repo: CustomerRepository) : ViewModel() {
    val query = MutableStateFlow("")
    val status = MutableStateFlow<CustomerStatus?>(null)
    val customers: StateFlow<List<Customer>?> = combine(query, status) { q, s -> q to s }
        .flatMapLatest { (q, s) -> repo.search(q, s) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

data class CustomerDetailState(
    val customer: Customer? = null,
    val memory: List<MemoryFact> = emptyList(),
    val timeline: List<Interaction> = emptyList(),
    val actions: List<SalesAction> = emptyList(),
    val calls: List<Call> = emptyList(),
    val loading: Boolean = true,
)

@HiltViewModel
class CustomerDetailViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val repo: CustomerRepository,
    actions: ActionRepository,
    calls: CallRepository,
) : ViewModel() {
    val customerId: String = checkNotNull(saved["customerId"])

    val state: StateFlow<CustomerDetailState> = combine(
        repo.observe(customerId), repo.memory(customerId), repo.timeline(customerId), actions.forCustomer(customerId),
        calls.search(CallFilter(customerId = customerId)).map { l -> l.map { it.call } },
    ) { c, m, t, a, cl -> CustomerDetailState(c, m, t, a, cl, loading = false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CustomerDetailState())

    fun addNote(text: String) = viewModelScope.launch { repo.addNote(customerId, text) }
    fun setStatus(s: CustomerStatus) = viewModelScope.launch { state.value.customer?.let { repo.save(it.copy(status = s)) } }
    fun delete(onDone: () -> Unit) = viewModelScope.launch { repo.delete(customerId); onDone() }
}

@HiltViewModel
class CustomerEditViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val repo: CustomerRepository,
    private val contacts: ContactsDataSource,
    private val time: TimeProvider,
) : ViewModel() {
    private val id: String? = saved.get<String>("customerId")?.takeIf { it.isNotBlank() }
    private val phone: String? = saved.get<String>("phone")?.takeIf { it.isNotBlank() }

    private val _form = MutableStateFlow<Customer?>(null)
    val form: StateFlow<Customer?> = _form.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    val isNew = id == null

    init {
        viewModelScope.launch {
            val now = time.nowMillis()
            _form.value = id?.let { repo.get(it) } ?: run {
                val contact = phone?.let { contacts.lookup(it) }
                Customer(
                    id = Ids.newId(), name = contact?.displayName.orEmpty(), phoneNumber = phone, email = contact?.email,
                    company = contact?.company, address = contact?.postalAddress,
                    source = if (contact != null) CustomerSource.CONTACT else CustomerSource.MANUAL, createdAt = now, updatedAt = now,
                )
            }
        }
    }

    fun update(block: (Customer) -> Customer) { _form.value = _form.value?.let(block) }

    fun save(onDone: (String) -> Unit) = viewModelScope.launch {
        val c = _form.value ?: return@launch
        if (c.name.isBlank()) { _error.value = "Name is required"; return@launch }
        if (isNew && c.phoneNumber != null) {
            val dup = repo.findByPhone(c.phoneNumber).firstOrNull()
            if (dup != null) { _error.value = "${dup.name} already has this number"; return@launch }
        }
        repo.save(c.copy(name = c.name.trim()))
        onDone(c.id)
    }
}
