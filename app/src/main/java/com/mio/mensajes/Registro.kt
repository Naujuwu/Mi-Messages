package com.mio.mensajes

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseOptions
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import java.util.concurrent.TimeUnit

// Registro del número en Mio Network: Firebase manda un código por SMS y lo comprueba
object Registro {
    private val blue = Color.rgb(10, 132, 255)
    private var busy = false

    fun auth(a: Context): FirebaseAuth? {
        if (FirebaseApp.getApps(a).isEmpty()) {
            val key = a.getString(R.string.mio_firebase_api_key)
            val app = a.getString(R.string.mio_firebase_app_id)
            val project = a.getString(R.string.mio_firebase_project_id)
            if (key.isBlank() || app.isBlank() || project.isBlank()) return null
            FirebaseApp.initializeApp(a, FirebaseOptions.Builder()
                .setApiKey(key).setApplicationId(app).setProjectId(project).build())
        }
        return FirebaseAuth.getInstance().apply { setLanguageCode("es") }
    }

    fun open(a: Activity, dark: Boolean) {
        Red.start(a)
        val auth = auth(a) ?: return notice(a, dark, tx("Falta configurar Firebase en res/values/firebase.xml", "Firebase setup is missing in res/values/firebase.xml"))
        val number = auth.currentUser?.phoneNumber
        if (number == null) askNumber(a, dark, auth, "")
        else iosAlert(a, dark, tx("Número registrado: $number", "Registered number: $number"), null, listOf(
            Choice("Listo".tr, blue),
            Choice("Cerrar sesión".tr, Color.rgb(255, 69, 58)) { Red.leave { auth.signOut() } }))
    }

    private fun notice(a: Activity, dark: Boolean, text: String) {
        if (!a.isFinishing && !a.isDestroyed) iosAlert(a, dark, text, null, listOf(Choice("Listo".tr, blue)))
    }

    private fun field(a: Activity, dark: Boolean, tip: String, type: Int, value: String) = EditText(a).apply {
        hint = tip; inputType = type; isSingleLine = true; setText(value)
        setTextColor(if (dark) Color.WHITE else Color.BLACK); setHintTextColor(Color.GRAY)
    }

    private fun askNumber(a: Activity, dark: Boolean, auth: FirebaseAuth, value: String) {
        val input = field(a, dark, "+1 809 555 1234", InputType.TYPE_CLASS_PHONE, value)
        iosAlert(a, dark, "Tu número con código de país".tr, input, listOf(
            Choice("Enviar código".tr, blue) {
                val number = input.text.toString().filter { it.isDigit() || it == '+' }
                if (!Regex("\\+[1-9]\\d{7,14}").matches(number)) {
                    Toast.makeText(a, "Escribe el número empezando por +".tr, Toast.LENGTH_LONG).show()
                    input.post { askNumber(a, dark, auth, number) }
                } else send(a, dark, auth, number)
            },
            Choice("Cancelar".tr)))
    }

    private fun send(a: Activity, dark: Boolean, auth: FirebaseAuth, number: String) {
        if (busy) return
        busy = true
        Toast.makeText(a, "Enviando código…".tr, Toast.LENGTH_SHORT).show()
        val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            // Algunos teléfonos verifican solos, sin escribir el código
            override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                busy = false
                signIn(a, dark, auth, credential, null)
            }
            override fun onVerificationFailed(e: FirebaseException) {
                busy = false
                notice(a, dark, when (e) {
                    is FirebaseAuthInvalidCredentialsException -> "El número no es válido".tr
                    is FirebaseTooManyRequestsException -> "Demasiados intentos. Prueba más tarde.".tr
                    else -> tx("No se pudo enviar el código: ${e.localizedMessage}", "Couldn't send the code: ${e.localizedMessage}")
                })
            }
            override fun onCodeSent(id: String, token: PhoneAuthProvider.ForceResendingToken) {
                busy = false
                if (auth.currentUser == null) askCode(a, dark, auth, id)
            }
        }
        PhoneAuthProvider.verifyPhoneNumber(PhoneAuthOptions.newBuilder(auth)
            .setPhoneNumber(number).setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(a).setCallbacks(callbacks).build())
    }

    private fun askCode(a: Activity, dark: Boolean, auth: FirebaseAuth, id: String) {
        if (a.isFinishing || a.isDestroyed) return
        val input = field(a, dark, "Código de 6 dígitos".tr, InputType.TYPE_CLASS_NUMBER, "")
        iosAlert(a, dark, "Escribe el código".tr, input, listOf(
            Choice("Verificar".tr, blue) {
                val code = input.text.toString().trim()
                if (auth.currentUser != null) return@Choice
                if (code.length != 6) input.post { askCode(a, dark, auth, id) }
                else signIn(a, dark, auth, PhoneAuthProvider.getCredential(id, code), id)
            },
            Choice("Cancelar".tr)))
    }

    private fun signIn(a: Activity, dark: Boolean, auth: FirebaseAuth, credential: PhoneAuthCredential, id: String?) {
        auth.signInWithCredential(credential).addOnCompleteListener { task ->
            if (task.isSuccessful) notice(a, dark, "Número registrado".tr)
            else if (task.exception is FirebaseAuthInvalidCredentialsException && id != null) {
                Toast.makeText(a, "Código incorrecto".tr, Toast.LENGTH_LONG).show()
                askCode(a, dark, auth, id)
            } else notice(a, dark, "No se pudo verificar. Inténtalo de nuevo.".tr)
        }
    }
}
