package org.midorinext.android.ui.preferences

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mozilla.components.concept.storage.Address
import mozilla.components.concept.storage.CreditCard
import mozilla.components.concept.storage.Login
import mozilla.components.concept.storage.NewCreditCardFields
import mozilla.components.concept.storage.UpdatableAddressFields
import mozilla.components.service.sync.autofill.AutofillCreditCardsAddressesStorage
import org.midorinext.android.storage.autofill.LoginAutofillRepository
import org.midorinext.android.diagnostics.DiagnosticOperation
import org.midorinext.android.diagnostics.DiagnosticsErrors
import javax.inject.Inject

data class SecureDataUiState(
    val loading: Boolean = false,
    val logins: List<Login> = emptyList(),
    val cards: List<CreditCard> = emptyList(),
    val addresses: List<Address> = emptyList(),
    val error: String? = null,
)

data class AddressForm(
    val name: String,
    val street: String,
    val city: String,
    val region: String,
    val postalCode: String,
    val country: String,
    val phone: String,
    val email: String,
)

@HiltViewModel
class SecureDataViewModel @Inject constructor(
    private val loginsStorage: LoginAutofillRepository,
    private val autofillStorage: AutofillCreditCardsAddressesStorage,
) : ViewModel() {
    private val _state = MutableStateFlow(SecureDataUiState())
    val state: StateFlow<SecureDataUiState> = _state.asStateFlow()
    private val operationMutex = Mutex()

    fun loadPasswords() = launchOperation(DiagnosticOperation.SAVED_DATA_LOAD) { refreshPasswords() }

    private suspend fun refreshPasswords() {
        val logins = loginsStorage.list().sortedBy { it.origin.lowercase() }
        _state.update { it.copy(logins = logins) }
    }

    fun loadAutofill() = launchOperation(DiagnosticOperation.SAVED_DATA_LOAD) { refreshAutofill() }

    private suspend fun refreshAutofill() {
        val cards = autofillStorage.getAllCreditCards().map { it.copy(cardNumber = "", cardCvv = null) }
        val addresses = autofillStorage.getAllAddresses()
        _state.update { it.copy(cards = cards, addresses = addresses) }
    }

    fun deleteLogin(guid: String) = launchOperation(DiagnosticOperation.SAVED_DATA_DELETE) {
        loginsStorage.delete(guid)
        refreshPasswords()
    }

    fun deleteCard(guid: String) = launchOperation(DiagnosticOperation.SAVED_DATA_DELETE) {
        autofillStorage.deleteCreditCard(guid)
        org.midorinext.android.sync.SyncLocalSignals.changed()
        refreshAutofill()
    }

    fun deleteAddress(guid: String) = launchOperation(DiagnosticOperation.SAVED_DATA_DELETE) {
        autofillStorage.deleteAddress(guid)
        org.midorinext.android.sync.SyncLocalSignals.changed()
        refreshAutofill()
    }

    fun addCard(
        name: String,
        number: String,
        expiryMonth: Int,
        expiryYear: Int,
    ) = launchOperation(DiagnosticOperation.SAVED_CARD_ADD) {
        val digits = number.filter(Char::isDigit)
        autofillStorage.addCreditCard(
            NewCreditCardFields(
                billingName = name.trim(),
                cardNumber = digits,
                expiryMonth = expiryMonth.toLong(),
                expiryYear = expiryYear.toLong(),
                cardType = cardType(digits),
                cardCvv = null,
            ),
        )
        org.midorinext.android.sync.SyncLocalSignals.changed()
        refreshAutofill()
    }

    fun addAddress(form: AddressForm) = launchOperation(DiagnosticOperation.SAVED_ADDRESS_ADD) {
        autofillStorage.addAddress(
            UpdatableAddressFields(
                name = form.name.trim(),
                organization = "",
                streetAddress = form.street.trim(),
                addressLevel3 = "",
                addressLevel2 = form.city.trim(),
                addressLevel1 = form.region.trim(),
                postalCode = form.postalCode.trim(),
                country = form.country.trim(),
                tel = form.phone.trim(),
                email = form.email.trim(),
            ),
        )
        org.midorinext.android.sync.SyncLocalSignals.changed()
        refreshAutofill()
    }

    fun clearError() = _state.update { it.copy(error = null) }

    private fun launchOperation(
        operationName: DiagnosticOperation,
        operation: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            operationMutex.withLock {
                _state.update { it.copy(loading = true, error = null) }
                runCatching { withContext(Dispatchers.IO) { operation() } }
                    .onSuccess {
                        _state.update { it.copy(loading = false) }
                    }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        DiagnosticsErrors.capture(error, operationName)
                        _state.update {
                            it.copy(loading = false, error = error.message ?: "Unable to update secure data")
                        }
                    }
            }
        }
    }
}

internal fun isValidCardNumber(number: String): Boolean {
    val digits = number.filter(Char::isDigit)
    if (digits.length !in 12..19) return false
    return digits.reversed().mapIndexed { index, char ->
        var value = char.digitToInt()
        if (index % 2 == 1) {
            value *= 2
            if (value > 9) value -= 9
        }
        value
    }.sum() % 10 == 0
}

private fun cardType(number: String): String = when {
    number.startsWith("4") -> "visa"
    number.startsWith("34") || number.startsWith("37") -> "amex"
    number.take(2).toIntOrNull() in 51..55 -> "mastercard"
    else -> "unknown"
}
