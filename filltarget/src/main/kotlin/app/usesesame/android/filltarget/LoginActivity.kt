package app.usesesame.android.filltarget

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

class LoginActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        val username = findViewById<EditText>(R.id.username)
        val status = findViewById<TextView>(R.id.status)
        findViewById<Button>(R.id.sign_in).setOnClickListener {
            status.text = getString(R.string.signed_in_as, username.text.toString())
        }
    }
}
