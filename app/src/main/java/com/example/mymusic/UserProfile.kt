package com.example.mymusic

import com.google.firebase.auth.AuthResult
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val DATABASE_URL = "https://freefy-c39d2-default-rtdb.asia-southeast1.firebasedatabase.app"

/** Creates /users/{uid} once. A returning user's data is never overwritten. */
fun createUserProfile(result: AuthResult, displayName: String? = null) {
    val user = result.user ?: return
    runCatching {
        val ref = FirebaseDatabase.getInstance(DATABASE_URL).getReference("users").child(user.uid)
        val profile = mapOf(
            "displayName" to (displayName ?: user.displayName ?: user.email?.substringBefore('@').orEmpty()),
            "email" to user.email.orEmpty(),
            "photoUrl" to user.photoUrl?.toString().orEmpty(),
            "createdAt" to ServerValue.TIMESTAMP
        )
        if (result.additionalUserInfo?.isNewUser == true) ref.setValue(profile)
        // Returning user: only fill in the node if it was never created
        else ref.runTransaction(object : Transaction.Handler {
            override fun doTransaction(data: MutableData): Transaction.Result {
                if (data.value == null) data.value = profile
                return Transaction.success(data)
            }

            override fun onComplete(error: DatabaseError?, committed: Boolean, snapshot: DataSnapshot?) {}
        })
    }
}

/** Name and photo already saved for this account, or null if they can't be read. */
suspend fun savedProfile(uid: String): Pair<String, String>? = withTimeoutOrNull(5000) {
    suspendCancellableCoroutine<Pair<String, String>?> { waiting ->
        FirebaseDatabase.getInstance(DATABASE_URL).getReference("users").child(uid).get()
            .addOnCompleteListener {
                val data = if (it.isSuccessful) it.result else null
                val name = data?.child("displayName")?.getValue(String::class.java)
                waiting.resume(
                    if (name.isNullOrEmpty()) null
                    else name to data.child("photoUrl").getValue(String::class.java).orEmpty()
                )
            }
    }
}