package com.example.calc // <-- इसे अपने ऐप के package नाम से बदल लें

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class WeatherActivity : AppCompatActivity() {

    private lateinit var etSearchCity: EditText
    private val SECRET_PIN = "9211"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_weather)

        etSearchCity = findViewById(R.id.etSearchCity)

        // जैसे ही टाइप हो रहा हो, नज़र रखें (TextWatcher)
        etSearchCity.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val enteredText = s.toString().trim()

                // जैसे ही '9211' टाइप होगा, तुरंत अंदर का असली ऐप खुल जाएगा
                if (enteredText == SECRET_PIN) {
                    openMainApp()
                }
            }

            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun openMainApp() {
        // सर्च बॉक्स खाली कर दें ताकि दोबारा आने पर न दिखे
        etSearchCity.text.clear()

        // असली ऐप (MainActivity) खोलें
        val intent = Intent(this, MainActivity::class.java)
        startActivity(intent)
        finish() // वेदर स्क्रीन को बैकस्टैक से हटा दें ताकि बैक दबाने पर ये दोबारा न दिखे
    }
}
