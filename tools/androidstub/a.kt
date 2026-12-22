package android.app
class ActivityManager { class MemoryInfo { @JvmField var totalMem=0L; @JvmField var availMem=0L; @JvmField var threshold=0L }
 fun getMemoryInfo(i: MemoryInfo) {} }
