package android.content
abstract class Context { abstract fun getSystemService(n:String):Any?; abstract val resources: R; companion object { const val ACTIVITY_SERVICE="activity" } }
class R { val displayMetrics=M() }
class M { @JvmField var widthPixels=0; @JvmField var heightPixels=0 }
