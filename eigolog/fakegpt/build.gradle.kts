plugins { id("com.android.application") }
// 自動テスト専用。ChatGPT と同じ動きをする代役で、配布するアプリには入らない
android { namespace = "fake"; compileSdk = 34; defaultConfig { applicationId = "com.openai.chatgpt"; minSdk = 29; targetSdk = 34 } }
