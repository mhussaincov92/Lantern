package com.localchat.app

import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.speech.RecognizerIntent
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import org.json.*
import java.io.*
import java.net.*
import java.util.Locale
import java.util.UUID
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.util.concurrent.TimeUnit

private data class ModelOption(val id:String,val isDownloaded:Boolean=true,val availabilityLabel:String?=null,val unavailableMessage:String?=null,val displayName:String?=null,val capabilitySummary:String="",val supportsModelManagement:Boolean=true)
private data class SavedServer(val name:String,val base:String,val key:String="",val backend:String="",val isCustomName:Boolean=false,val apiProtocol:String="",val serverType:String="")
private data class Server(val name:String,val base:String,val models:List<ModelOption>,val apiProtocol:String,val hasCacheMetadata:Boolean=false,val serverType:String="",val serverVersion:String="",val serverDetails:String="")
private data class FetchedModels(val models:List<ModelOption>,val apiProtocol:String,val serverVersion:String="",val runningModels:List<String> = emptyList(),val serverType:String="",val serverDetails:String="")
private data class Turn(val user:String,val answer:String="",val image:String?=null,val tokenCount:Int=0,val speedTps:Double=0.0,val images:List<String> = image?.let(::listOf) ?: emptyList(),val audio:String?=null,val id:String=java.util.UUID.randomUUID().toString(),val createdAt:Long=System.currentTimeMillis(),val imageReferences:List<StoredAttachmentReference> = emptyList(),val audioReference:StoredAttachmentReference?=null)
data class TtsVoiceOption(
 val name:String,
 val label:String,
 val searchText:String=label,
 val localeDisplayName:String="",
 val localeTag:String="",
 val qualityLabel:String="Unknown",
 val latencyLabel:String="Unknown",
 val networkRequired:Boolean=false,
 val features:List<String> = emptyList()
)
private const val MAX_PROMPT_IMPORT_BYTES = 1L * 1024L * 1024L
private const val MAX_SETTINGS_IMPORT_BYTES = 10L * 1024L * 1024L
private val settingsBackupKeys=setOf("url","model","key","saved_servers","server_url_explicitly_configured","auto_start","auto_read","speech_rate","system_prompt","trim_context","context_turn_limit","omit_images","ultra_low_ram","image_max_dimension","image_jpeg_quality","max_images_per_turn","show_image_previews","show_speed","speak_speed","show_ocr","keep_awake","audio_cues","camera_countdown","camera_haptics","volume_shutter","single_image_openai","selected_prompt","system_prompts","tts_engine","tts_voice","guided_focus_cues","focus_lock_haptic","focus_lock_speech","auto_torch_low_light","handsfree_loop","quick_chat","volume_down_voice","ollama_num_ctx","ollama_keep_alive","strip_think_tts","no_think_mode","stream_tts")

class MainActivity:ComponentActivity(){
  var assistantLaunchVersion by mutableIntStateOf(0)
   private set

  private lateinit var conversationDatabase:LanternDatabase
  private lateinit var attachmentStore:AttachmentStore
  internal lateinit var conversationRepository:ConversationRepository
 var onImage:((String)->Unit)?=null;var onImages:((List<String>)->Unit)?=null;var onImageBatchState:((Boolean,Int)->Unit)?=null;var onQuickImage:((String)->Unit)?=null;var onQuickImages:((List<String>)->Unit)?=null;var quickPrompt:String?=null;var onSpeakingState:((Boolean)->Unit)?=null;var onTtsFinished:(()->Unit)?=null;var onTextFile:((String)->Unit)?=null;var onAudioClip:((String,Int)->Unit)?=null;var onAudioRecordingState:((Boolean)->Unit)?=null;var onVoiceInputState:((Boolean)->Unit)?=null;var onHandsFreeVoice:((String)->Unit)?=null;var onTtsError:(()->Unit)?=null;var onPermissionIssue:((String)->Unit)?=null;var initialText:String?=null;var initialImage:Uri?=null;var initialImages:List<Uri> = emptyList();var isIncomingShare=false;var exportText=""
 private lateinit var tts:TextToSpeech;var isTtsReady=false;private var ttsGeneration=0;private var activeVoiceName:String?=null;private var queuedSpeech:String?=null;private val ttsQueue=ArrayDeque<String>();private var isQueueActive=false;private var streamSessionOpen=false;private var utteranceSequence=0L;private var activeUtteranceId:String?=null;private var activeUtteranceText:String?=null;private var speechRateValue=1f;private val toneGenerator by lazy{ToneGenerator(AudioManager.STREAM_NOTIFICATION,45)}
 var includeHistoryInBackup=false
 private val imageDecodePermit=Semaphore(1)
 @Volatile var activeStreamingCall:Call?=null
  set(value){
   field=value
   (application as? LanternApplication)?.setActiveStreamingCall(value)
  }
 var availableTtsEngines:List<Pair<String,String>> = emptyList(); private set
 var availableTtsVoices:List<TtsVoiceOption> = emptyList(); private set
 val currentTtsVoiceName:String?
  get() = if(::tts.isInitialized)runCatching{tts.voice?.name}.getOrNull() else null
 var onTtsCatalogChanged:(()->Unit)?=null
 private var pendingVoice:((String)->Unit)?=null;private var pendingVoicePreview:((String)->Unit)?=null;private var voiceRecognitionActive=false;private var voiceStopRequested=false;private var voiceCuePlayed=false;private var voiceUseCustomAudio=false;private val voiceTranscript=VoiceTranscriptAccumulator();private val voiceSessionGuard=VoiceRecognitionSessionGuard();private var voiceSessionId:Long?=null;private var voicePartialText:String?=null;private var voiceManagedMicrophoneFallbackAttempted=false;private var speechRecognizer:SpeechRecognizer?=null;private var voiceAudioSource:VoiceAudioSource?=null;private var voiceAudioJob:Job?=null;private var voiceFinishJob:Job?=null;private var pendingAudioRecord=false;private var pendingCameraPrompt:String?=null;private var pendingCameraQuick=false;private var pendingCameraMaxPhotos=4;private var pendingGalleryMaxPhotos=4;private var pendingScan:(()->Unit)?=null;var voiceInputSettingsRequired=false;private set;var ttsInitializationError=false
 var handsFreeJob:Job?=null
 private var voiceRestartJob:Job?=null
 private var audioRecordJob:Job?=null
 @Volatile private var isRecordingAudioFlag=false
 private var notificationPermissionPrompted=false
 val gallery=registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)){uris->if(uris.isNotEmpty())processBatch(uris,maxPhotos=pendingGalleryMaxPhotos)}
 val textFile=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)lifecycleScope.launch(Dispatchers.IO){val result=runCatching{contentResolver.openInputStream(uri)?.use{stream->val out=ByteArrayOutputStream();val buffer=ByteArray(8192);var total=0;while(true){val n=stream.read(buffer);if(n<0)break;total+=n;require(total<=1_048_576){"File exceeds 1 MiB"};out.write(buffer,0,n)};out.toString(Charsets.UTF_8.name())}?:error("File could not be opened")};withContext(Dispatchers.Main){result.onSuccess{if(it.isBlank())announce("The selected file is empty")else onTextFile?.invoke(it)}.onFailure{announce("Could not attach text file: ${it.message}")}}}}
 private val cameraScreen=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){r->if(r.resultCode==RESULT_OK){val paths=r.data?.getStringArrayListExtra("photo_paths")?:r.data?.getStringExtra("photo_path")?.let{arrayListOf(it)};Log.i("LanternPhotoFlow","camera_result count=${paths?.size?:0} quick=$pendingCameraQuick exists=${paths?.count{File(it).isFile}?:0}");if(paths!=null){if(pendingCameraQuick&&paths.size==1)process(Uri.fromFile(File(paths.single())),true,false)else processBatch(paths.map{Uri.fromFile(File(it))},false,pendingCameraMaxPhotos)};pendingCameraQuick=false}else{Log.i("LanternPhotoFlow","camera_result cancelled code=${r.resultCode}");pendingCameraQuick=false}}
  val export=registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->if(uri!=null)runCatching{contentResolver.openOutputStream(uri)?.use{it.write(exportText.toByteArray())}}.onFailure{onPermissionIssue?.invoke("Export failed: ${it.message}")}}
  var transferText:String=""
  val exportPrompt=registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->if(uri!=null)runCatching{contentResolver.openOutputStream(uri)?.bufferedWriter()?.use{it.write(transferText)}}.onFailure{onPermissionIssue?.invoke("Prompt export failed: ${it.message}")}}
  val importPrompt=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)runCatching{contentResolver.openInputStream(uri)?.let{BoundedTextImport.read(it,MAX_PROMPT_IMPORT_BYTES)}?:error("File could not be opened")}.onSuccess{transferText=it;onPromptImported?.invoke(it)}.onFailure{onPermissionIssue?.invoke("Prompt import failed: ${it.message}")}}
  val exportBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
   if (uri != null) lifecycleScope.launch(Dispatchers.IO) {
    val result = runCatching {
     val prefs = getSharedPreferences("settings", 0)
     // This JSON format is intentionally credential-free. API keys remain
     // on the exporting device; a matching server profile on the receiving
     // device keeps its existing local key during import.
     val json = PlainSettingsBackup.export(prefs.all, settingsBackupKeys)
     if (includeHistoryInBackup) {
      val (history, historyTimes) = conversationRepository.exportTextHistory()
      json.put("history", history)
      json.put("history_times", historyTimes)
     }
     val backupText = json.toString(2)
     require(backupText.toByteArray(Charsets.UTF_8).size.toLong() <= MAX_SETTINGS_IMPORT_BYTES) {
      "Backup exceeds the 10 MiB import limit; disable chat history or reduce the amount of saved history."
     }
     contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
      it.write(backupText)
     } ?: error("File could not be opened")
    }
    withContext(Dispatchers.Main) {
     result.onSuccess { announce("Settings backup exported successfully") }
      .onFailure { onPermissionIssue?.invoke("Settings export failed: ${it.message}") }
    }
   }
  }
   val importBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) lifecycleScope.launch(Dispatchers.IO) {
     var restoredHistoryCount = 0
     val result = runCatching {
      val json = contentResolver.openInputStream(uri)?.use { stream ->
       JSONObject(BoundedTextImport.read(stream, MAX_SETTINGS_IMPORT_BYTES))
      } ?: error("File could not be opened")
      validateSettingsBackup(json, settingsBackupKeys)
      val prefs = getSharedPreferences("settings", 0)
      // Old JSON exports may contain credentials. Drop those secrets, and
      // preserve a local key only when a saved-server URL matches this device.
      val safeImport = PlainSettingsBackup.sanitizeForImport(
       json,
       prefs.getString("saved_servers", "[]")
      )
      // Merge only safe values present in the backup. Partial backups must
      // never erase newer settings that they do not know about.
      val editor = prefs.edit()
      if (safeImport.has("url")) {
       // Importing a server URL is an explicit user action. Older exports do
       // not contain this marker, so infer intent from a non-empty imported URL.
       val configured = if (safeImport.has("server_url_explicitly_configured")) {
        safeImport.optBoolean("server_url_explicitly_configured", false)
       } else {
        safeImport.optString("url").isNotBlank()
       }
       editor.putBoolean("server_url_explicitly_configured", configured)
      }
      if (safeImport.has("url") && PlainSettingsBackup.shouldClearActiveCredential(
        prefs.getString("url", ""),
        safeImport.optString("url")
      )) {
       // A local key belongs to the old active endpoint. Never carry it across
       // a server URL change during restore.
       editor.remove("key")
      }
      safeImport.keys().asSequence()
       .filter { it in settingsBackupKeys || it.startsWith("server_settings_") }
       .forEach { key ->
        val value = safeImport.get(key)
        when (value) {
         JSONObject.NULL -> editor.remove(key)
         is Boolean -> editor.putBoolean(key, value)
         is Int -> editor.putInt(key, value)
         is Long -> editor.putLong(key, value)
         is Double -> editor.putFloat(key, value.toFloat())
         is String -> editor.putString(key, value)
         is JSONArray -> editor.putStringSet(
          key,
          (0 until value.length()).map { value.getString(it) }.toSet()
         )
        }
       }
       // Older JSON backups predate the granular RAM Saver values. Translate
       // their two legacy switches only when the newer values are absent.
       if(safeImport.has("trim_context")&&!safeImport.has("context_turn_limit")){
        editor.putInt("context_turn_limit",if(safeImport.optBoolean("trim_context",true))RamSaverPolicy.DEFAULT_CONTEXT_TURNS else 0)
       }
       if(safeImport.has("ultra_low_ram")&&!safeImport.has("image_max_dimension")){
        editor.putInt("image_max_dimension",if(safeImport.optBoolean("ultra_low_ram",false))512 else RamSaverPolicy.DEFAULT_IMAGE_MAX_DIMENSION)
       }

      // SQLite is the canonical conversation store. Restoring only the legacy
      // SharedPreferences mirror would appear to succeed but remain invisible
      // after the one-time migration marker has been written.
      val history = safeImport.optJSONObject("history")
      if (history != null) {
       restoredHistoryCount = conversationRepository.restoreBackupHistory(
        history,
        safeImport.optJSONObject("history_times") ?: JSONObject()
       )
      }
      check(editor.commit()) { "Settings could not be written to storage" }
      restoredHistoryCount
     }
     withContext(Dispatchers.Main) {
      result.onSuccess { count ->
       announce(
        if (count > 0) "Settings restored. $count conversations imported or updated. Server credentials were not imported."
        else "Settings restored. Credentials were not imported; existing keys for matching saved servers were retained."
       )
       recreate()
      }.onFailure { error ->
       val detail = if (restoredHistoryCount > 0) {
        "Chat history was imported ($restoredHistoryCount conversations), but the settings could not be fully restored. "
       } else {
        "Settings restore failed: "
       }
       onPermissionIssue?.invoke(detail + error.message)
      }
     }
    }
   }
  var onPromptImported:((String)->Unit)?=null
 private val cameraPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok)launchCamera()else onPermissionIssue?.invoke("Camera access is needed to capture a photo. You can grant it in Lantern app settings.")}
 private val microphonePermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){ok->
  if(ok){
   if(pendingAudioRecord){
    pendingAudioRecord=false
    beginWavRecording()
   }else if(pendingVoice!=null){
    launchVoice()
   }
  }else{
   pendingAudioRecord=false
   pendingVoice=null
   voiceSessionId?.let{voiceSessionGuard.release(it)}
   voiceSessionId=null
   voiceRecognitionActive=false
   onVoiceInputState?.invoke(false)
   voiceRestartJob?.cancel()
   voiceRestartJob=null
   onPermissionIssue?.invoke("Microphone access is needed for voice input and audio recording. You can grant it in Lantern app settings.")
  }
 }
 private val notificationPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){ _-> }
 private val wifiPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){ok->if(ok)pendingScan?.invoke()else onPermissionIssue?.invoke("Nearby devices access is needed to discover local Wi-Fi servers. You can grant it in Lantern app settings.");pendingScan=null}
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);assistantLaunchVersion=if(intent.action==Intent.ACTION_ASSIST&&AssistantLaunchToken.consume(intent.getStringExtra(AssistantLaunchToken.EXTRA)))1 else 0;isIncomingShare=intent.action==Intent.ACTION_SEND||intent.action==Intent.ACTION_SEND_MULTIPLE;if(intent.action==Intent.ACTION_SEND){if(intent.type?.startsWith("text/")==true)initialText=intent.getStringExtra(Intent.EXTRA_TEXT);if(intent.type?.startsWith("image/")==true)initialImage=intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?:intent.clipData?.takeIf{it.itemCount>0}?.getItemAt(0)?.uri};if(intent.action==Intent.ACTION_SEND_MULTIPLE&&intent.type?.startsWith("image/")==true)initialImages=(intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?:intent.clipData?.let{clip->(0 until clip.itemCount).mapNotNull{clip.getItemAt(it).uri}}?:emptyList())
  val migrationPreferences=getSharedPreferences("settings",0)
  speechRateValue=migrationPreferences.getFloat("speech_rate",1f)
  activeVoiceName=migrationPreferences.getString("tts_voice",null)
  initializeTts(migrationPreferences.getString("tts_engine",null))
  val legacyConversationSnapshot=migrationPreferences.all.toMap()
  // Durable storage is owned by the Application, not this Activity. Android
  // may destroy the Activity while a cancelled generation is saving its final checkpoint.
  val storage = application as LanternApplication
  conversationDatabase = storage.conversationDatabase
  attachmentStore = storage.attachmentStore
  conversationRepository = storage.conversationRepository
  lifecycleScope.launch(Dispatchers.IO){
   try{
    val result=LegacyConversationMigration.migrate(conversationDatabase,legacyConversationSnapshot,attachmentStore)
    Log.i("LanternStorage","legacy migration alreadyMigrated=${result.alreadyMigrated} conversations=${result.conversationsImported} messages=${result.messagesImported} attachments=${result.attachmentsPreserved}")
   }catch(error:Exception){
    Log.e("LanternStorage","Legacy conversation migration failed; original preferences were retained",error)
   }finally{
    // The Application owns this database; it remains available across Activity recreation.
   }
   runCatching {
    val removed=conversationRepository.cleanupUnreferencedAttachments()
    if(removed>0)Log.i("LanternStorage","Removed $removed unreferenced attachment files")
   }.onFailure { error ->
    Log.e("LanternStorage","Attachment orphan cleanup failed; files were left for a later retry",error)
   }
   withContext(Dispatchers.Main){
    setContent{App(this@MainActivity)}
   }
  }
 }

 override fun onNewIntent(intent:Intent){
  super.onNewIntent(intent)
  setIntent(intent)
  if(intent.action==Intent.ACTION_ASSIST&&
   AssistantLaunchToken.consume(intent.getStringExtra(AssistantLaunchToken.EXTRA))){
   assistantLaunchVersion++
  }
 }

 private fun initializeTts(enginePackage:String?){
  Log.i("LanternTTS","binding selected engine=${enginePackage?.takeIf{it.isNotBlank()}?:"system-default"}")
  // Advance the engine generation before stopping the previous instance. Any
  // callback already in flight from that instance is now stale and must be ignored.
  val generation=++ttsGeneration
  if(::tts.isInitialized){
   // The current chunk was removed from the queue when it was submitted. Put it
   // back at the front so changing engines does not silently truncate the reply.
   if(isQueueActive)activeUtteranceText?.takeIf{it.isNotBlank()}?.let{ttsQueue.addFirst(it)}
   activeUtteranceId=null
   activeUtteranceText=null
   isQueueActive=false
   runCatching{tts.stop();tts.shutdown()}
  }
  isTtsReady=false
  ttsInitializationError=false
  availableTtsEngines=emptyList()
  availableTtsVoices=emptyList()
  val listener=TextToSpeech.OnInitListener{result->
   runOnUiThread{
    if(generation!=ttsGeneration)return@runOnUiThread
    if(result==TextToSpeech.SUCCESS){
     Log.i("LanternTTS","TextToSpeech initialisation succeeded requestedEngine=${enginePackage?.takeIf{it.isNotBlank()}?:"system-default"} systemDefault=${tts.defaultEngine} actualEnginePackageNotExposedByPublicApi=true")
     runCatching{tts.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANT).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());tts.language=Locale.getDefault();tts.setSpeechRate(speechRateValue);activeVoiceName?.let{name->tts.voices?.firstOrNull{it.name==name}?.let{tts.voice=it}}}
     availableTtsEngines=runCatching{val engines=tts.engines.distinctBy{it.name};val labels=engines.groupingBy{it.label?.takeIf(String::isNotBlank)?:it.name}.eachCount();engines.map{engine->val label=engine.label?.takeIf(String::isNotBlank)?:engine.name;engine.name to if((labels[label]?:0)>1)"$label (${engine.name.substringAfterLast('.')})" else label}}.getOrDefault(emptyList())
      availableTtsVoices=runCatching{
       tts.voices.orEmpty()
        .sortedWith(compareBy<Voice>{it.locale.displayName}.thenBy{it.name})
        .mapIndexed{index,voice->
         val features=voice.features.orEmpty().toList().sorted()
         val localeName=voice.locale.displayName
         val localeTag=voice.locale.toLanguageTag()
         val label=displayTtsVoiceName(voice,index)
         val network=voice.isNetworkConnectionRequired
         val quality=ttsQualityLabel(voice.quality)
         val latency=ttsLatencyLabel(voice.latency)
         val search=listOf(label,localeName,localeTag,voice.name,quality,latency,features.joinToString(" ")).joinToString(" ")
         TtsVoiceOption(voice.name,label,search,localeName,localeTag,quality,latency,network,features)
        }
      }.getOrDefault(emptyList())
     isTtsReady=true
     ttsInitializationError=false
     tts.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
      override fun onStart(id:String?){
       runOnUiThread{
        if(generation==ttsGeneration&&id==activeUtteranceId){Log.i("LanternTTS","utterance started id=$id requested=${enginePackage?.takeIf{it.isNotBlank()}?:"system-default"} systemDefault=${tts.defaultEngine}");onSpeakingState?.invoke(true)}
       }
      }
      override fun onDone(id:String?){
       runOnUiThread{
        if(generation==ttsGeneration&&id==activeUtteranceId){
         activeUtteranceId=null
         activeUtteranceText=null
         isQueueActive=false
         pumpTtsQueue()
        }
       }
      }
      override fun onError(id:String?){
       Log.e("LanternTTS","utterance error id=$id requested=${enginePackage?.takeIf{it.isNotBlank()}?:"system-default"} systemDefault=${tts.defaultEngine}")
       runOnUiThread{
        if(generation==ttsGeneration&&id==activeUtteranceId){
         activeUtteranceId=null
         activeUtteranceText=null
         ttsQueue.clear()
         isQueueActive=false
         isTtsReady=false
         ttsInitializationError=true
         Log.e("LanternTTS","speech paused after utterance error; selected engine restart is required")
         // Keep streamSessionOpen unchanged. The chat producer may still be
         // sending sentences; only finishStreamingSpeech closes that session.
         onSpeakingState?.invoke(false)
         onTtsError?.invoke()
        }
       }
      }
      override fun onStop(id:String?,interrupted:Boolean){
       Log.w("LanternTTS","utterance stopped id=$id interrupted=$interrupted requested=${enginePackage?.takeIf{it.isNotBlank()}?:"system-default"} systemDefault=${tts.defaultEngine}")
       runOnUiThread{
        if(generation==ttsGeneration&&id==activeUtteranceId){
         activeUtteranceId=null
         activeUtteranceText=null
         ttsQueue.clear()
         isQueueActive=false
         onSpeakingState?.invoke(false)
        }
       }
      }
     })
     onTtsCatalogChanged?.invoke()
     queuedSpeech?.also{queuedSpeech=null;speakReady(it)}
     if(ttsQueue.isNotEmpty()&&!isQueueActive)pumpTtsQueue()
    }else{
     Log.e("LanternTTS","TextToSpeech initialisation failed requestedEngine=${enginePackage?.takeIf{it.isNotBlank()}?:"system-default"} result=$result")
     isTtsReady=false
     ttsInitializationError=true
     queuedSpeech=null
     ttsQueue.clear()
     activeUtteranceId=null
     activeUtteranceText=null
     isQueueActive=false
     // Preserve streamSessionOpen so a later working engine can resume while
     // generation is still producing text. The producer closes it explicitly.
     onSpeakingState?.invoke(false)
     onTtsError?.invoke()
     onTtsCatalogChanged?.invoke()
    }
   }
  }
  tts=if(enginePackage.isNullOrBlank())TextToSpeech(this,listener)else TextToSpeech(this,listener,enginePackage)
 }
  private fun displayTtsVoiceName(voice:Voice,index:Int):String{
   val name=voice.name
   val features=voice.features.orEmpty()
   val providerDisplayName=features.firstOrNull{it.startsWith("pocket-tts-display-name:")}
    ?.removePrefix("pocket-tts-display-name:")
    ?.takeIf{it.isNotBlank()}
    ?.let{encoded->
     runCatching{
      String(Base64.decode(encoded,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),Charsets.UTF_8)
       .trim().takeIf{it.isNotBlank()}
     }.getOrNull()
    }
   if(providerDisplayName!=null){
    return when{
     "custom" in features->"Custom: $providerDisplayName"
     "builtin" in features->"Built-in: $providerDisplayName"
     else->providerDisplayName
    }
   }
   if("pocket-tts" in features){
    val suffix=name.removePrefix("pocket-")
    if("builtin" in features){
     val marker=suffix.indexOf("-b-")
     if(marker>=0)return "Built-in: ${humaniseTtsIdentifier(suffix.substring(marker+3))}"
    }
    if("custom" in features){
     val marker=suffix.indexOf("-c-")
     val identifier=if(marker>=0)suffix.substring(marker+3) else name
     return "Custom voice (ID ending ${identifier.takeLast(4)})"
    }
   }
   val shortName=name.substringAfterLast('.')
   val opaque=shortName.length>40||shortName.matches(Regex("[0-9a-fA-F-]{16,}"))
   return if(opaque)"Provider voice ${index+1}" else humaniseTtsIdentifier(shortName)
  }

  private fun humaniseTtsIdentifier(raw:String):String{
   val words=raw
    .replace(Regex("([a-z])([A-Z])"),"$1 $2")
    .replace(Regex("[._-]+")," ")
    .trim()
    .split(Regex("\\s+"))
    .filter{it.isNotBlank()}
   return words.joinToString(" "){word->word.replaceFirstChar{if(it.isLowerCase())it.titlecase(Locale.ROOT) else it.toString()}}
    .ifBlank{"Provider voice"}
  }

  private fun ttsQualityLabel(value:Int):String=when(value){
   Voice.QUALITY_VERY_HIGH->"Very high"
   Voice.QUALITY_HIGH->"High"
   Voice.QUALITY_NORMAL->"Normal"
   Voice.QUALITY_LOW->"Low"
   Voice.QUALITY_VERY_LOW->"Very low"
   else->"Not reported ($value)"
  }

  private fun ttsLatencyLabel(value:Int):String=when(value){
   Voice.LATENCY_VERY_LOW->"Very low"
   Voice.LATENCY_LOW->"Low"
   Voice.LATENCY_NORMAL->"Normal"
   Voice.LATENCY_HIGH->"High"
   Voice.LATENCY_VERY_HIGH->"Very high"
   else->"Not reported ($value)"
  }

 fun selectTtsEngine(enginePackage:String){
  val prefs=getSharedPreferences("settings",0)
  val currentPackage=prefs.getString("tts_engine","")?:""
  if(currentPackage==enginePackage){
   announce("That speech engine is already selected. Use Choose Voice to open the separate voice picker.")
   return
  }
  prefs.edit().putString("tts_engine",enginePackage).remove("tts_voice").apply()
  activeVoiceName=null
  initializeTts(enginePackage.takeIf{it.isNotBlank()})
 }
 fun restartSelectedTtsEngine(){
  val prefs=getSharedPreferences("settings",0)
  val selectedEngine=prefs.getString("tts_engine",null)
  activeVoiceName=prefs.getString("tts_voice",null)
  Log.i("LanternTTS","manual engine restart requested selected=${selectedEngine?.takeIf{it.isNotBlank()}?:"system-default"}")
  announce("Restarting the selected speech engine.")
  initializeTts(selectedEngine?.takeIf{it.isNotBlank()})
 }
 fun selectTtsVoice(name:String){activeVoiceName=name.takeIf{it.isNotBlank()};val prefs=getSharedPreferences("settings",0);val edit=prefs.edit();if(name.isBlank())edit.remove("tts_voice")else edit.putString("tts_voice",name);edit.apply();if(name.isBlank())initializeTts(prefs.getString("tts_engine",null))else if(isTtsReady)availableTtsVoices.firstOrNull{it.name==name}?.let{v->runCatching{tts.voice=tts.voices.first{it.name==v.name}}}}
 fun vibratePhoto(){if(!getSharedPreferences("settings",0).getBoolean("camera_haptics",true))return;runCatching{val vibrator=if(android.os.Build.VERSION.SDK_INT>=31)getSystemService(android.os.VibratorManager::class.java).defaultVibrator else @Suppress("DEPRECATION") getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator;if(android.os.Build.VERSION.SDK_INT>=26)vibrator.vibrate(android.os.VibrationEffect.createOneShot(45,android.os.VibrationEffect.DEFAULT_AMPLITUDE))else @Suppress("DEPRECATION") vibrator.vibrate(45)}}
 fun requestCamera(prompt:String?=null,quick:Boolean=prompt!=null,maxPhotos:Int=4){
  val remaining=maxPhotos.coerceIn(0,RamSaverPolicy.DEFAULT_MAX_IMAGES)
  if(remaining==0){announce("The photo limit for this message has already been reached.");return}
  pendingCameraPrompt=prompt;pendingCameraQuick=quick;pendingCameraMaxPhotos=remaining
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)launchCamera()
  else{announce("Lantern needs camera permission to take a photo.");cameraPermission.launch(Manifest.permission.CAMERA)}
 }
 private fun launchCamera(){quickPrompt=pendingCameraPrompt;pendingCameraPrompt=null;cameraScreen.launch(Intent(this,CameraActivity::class.java).putExtra("max_photos",if(pendingCameraQuick)1 else pendingCameraMaxPhotos))}
 fun requestVoice(cb:(String)->Unit){
  requestVoiceInternal(onPartial=null,cb=cb)
 }

 fun requestVoice(onPartial:(String)->Unit,cb:(String)->Unit){
  requestVoiceInternal(onPartial=onPartial,cb=cb)
 }

 private fun requestVoiceInternal(onPartial:((String)->Unit)?,cb:(String)->Unit){
  if(isRecordingAudioFlag){
   announce("Stop the current audio recording before starting voice input.")
   return
  }
  if(pendingAudioRecord){
   announce("Audio recording is already waiting for microphone permission. Complete or cancel that request before starting voice input.")
   return
  }
  if(voiceRecognitionActive||pendingVoice!=null){
   announce("Voice input is already active. Tap Stop voice input to keep the words captured so far.")
   return
  }
  stopSpeak()
  voiceRestartJob?.cancel()
  voiceRestartJob=null
  voiceFinishJob?.cancel()
  voiceFinishJob=null
  voiceTranscript.clear()
  voicePartialText=null
  voiceManagedMicrophoneFallbackAttempted=false
  voiceStopRequested=false
  voiceCuePlayed=false
  voiceSessionId=voiceSessionGuard.begin()
  voiceUseCustomAudio=Build.VERSION.SDK_INT>=33
  pendingVoice=cb
  pendingVoicePreview=onPartial
  voiceRecognitionActive=true
  onVoiceInputState?.invoke(true)
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){
   launchVoice()
  }else{
   announce("Lantern needs microphone permission for voice input.")
   microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
  }
 }

 private fun publishVoicePreview(){
  if(!voiceRecognitionActive||voiceStopRequested)return
  pendingVoicePreview?.invoke(voiceTranscript.preview(voicePartialText))
 }

 private fun launchVoice(){
  val sessionId=voiceSessionId?:return
  when(VoicePermissionLaunchPolicy.decide(
    sessionIsCurrent=voiceSessionId==sessionId&&voiceSessionGuard.isCurrent(sessionId),
    requestIsPending=pendingVoice!=null,
    recognitionIsActive=voiceRecognitionActive,
    stopRequested=voiceStopRequested
  )){
   VoicePermissionLaunchDecision.START -> Unit
   VoicePermissionLaunchDecision.STOPPED -> {
    finishVoiceInput("Voice input was stopped before microphone permission was granted.")
    return
   }
   VoicePermissionLaunchDecision.STALE -> return
  }
  val selectedRecognitionService=android.provider.Settings.Secure.getString(
   contentResolver,
   VOICE_RECOGNITION_SERVICE_SETTING
  )
  val installedRecognitionServices=packageManager.queryIntentServices(
   Intent(android.speech.RecognitionService.SERVICE_INTERFACE),0
  ).mapNotNull{resolveInfo->
   resolveInfo.serviceInfo?.let{info->ComponentName(info.packageName,info.name).flattenToString()}
  }.toSet()
  if(!SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
    selectedRecognitionService,
    packageName,
    installedRecognitionServices
  )){
   Log.w("LanternVoice","no usable external default voice recognition provider is selected")
   voiceInputSettingsRequired=true
   finishVoiceInput("No usable speech recognition provider is selected. Choose an installed provider in Android Voice Input settings, then try again.")
   onPermissionIssue?.invoke("Android has no usable external speech recognition provider selected. Choose an installed provider in Voice Input settings. If none is listed, install a speech recognition provider.")
   return
  }
  if(!SpeechRecognizer.isRecognitionAvailable(this)){
   finishVoiceInput("No speech recognition service is available on this device.")
   return
  }
  try{
   speechRecognizer=SpeechRecognizer.createSpeechRecognizer(this).also{recognizer->
    recognizer.setRecognitionListener(object:RecognitionListener{
     private fun isCurrentSession():Boolean =
      isCurrentVoiceRecognitionSession(sessionId,recognizer)
     override fun onReadyForSpeech(params:Bundle?){
      if(!isCurrentSession())return
      if(!voiceCuePlayed){
       voiceCuePlayed=true
       playCue("start")
       announce("Listening. Pause for as long as you need. Tap Stop voice input to use the words captured so far.")
      }
     }
     override fun onBeginningOfSpeech()=Unit
     override fun onRmsChanged(rmsdB:Float)=Unit
     override fun onBufferReceived(buffer:ByteArray?)=Unit
     override fun onEndOfSpeech()=Unit
     override fun onPartialResults(partialResults:Bundle?){
      if(!isCurrentSession())return
      voicePartialText=SpeechRecognitionResult.firstUsableTranscript(
       partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
      )
      publishVoicePreview()
     }
     override fun onEvent(eventType:Int,params:Bundle?)=Unit
     override fun onSegmentResults(segmentResults:Bundle){
      if(!isCurrentSession())return
      val segment=SpeechRecognitionResult.firstUsableTranscript(
       segmentResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
      )
      voiceTranscript.appendSegment(segment)
      voicePartialText=null
      publishVoicePreview()
     }
     override fun onEndOfSegmentedSession(){
      if(isCurrentSession())handleVoiceRecognitionEnd()
     }
     override fun onResults(results:Bundle?){
      if(!isCurrentSession())return
      val finalText=SpeechRecognitionResult.firstUsableTranscript(
       results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
      )
      voiceTranscript.appendFinal(finalText)
      voicePartialText=null
      publishVoicePreview()
      handleVoiceRecognitionEnd()
     }
     override fun onError(error:Int){
      if(!isCurrentSession())return
      val errorName=SpeechRecognitionRecoveryPolicy.errorName(error)
      Log.w("LanternVoice","recognition segment ended error=$errorName($error) audioMode=${if(voiceUseCustomAudio)"custom" else "system"} fallbackAttempted=$voiceManagedMicrophoneFallbackAttempted accumulatedChars=${voiceTranscript.value.length}")
      if(SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
        error=error,
        customAudioInUse=voiceUseCustomAudio,
        fallbackAlreadyAttempted=voiceManagedMicrophoneFallbackAttempted,
        stopRequested=voiceStopRequested
      )){
       // Some recognizers accept the custom ParcelFileDescriptor request but
       // reject it asynchronously. Preserve partial words, then retry once
       // with Android's normal microphone-managed recognition path.
       voiceTranscript.appendFinal(voicePartialText)
       voicePartialText=null
       publishVoicePreview()
       voiceManagedMicrophoneFallbackAttempted=true
       voiceUseCustomAudio=false
       Log.w("LanternVoice","custom audio returned ERROR_CLIENT; retrying once with Android-managed microphone")
       restartVoiceRecognitionSegment()
      }else if(!voiceStopRequested&&error in listOf(SpeechRecognizer.ERROR_NO_MATCH,SpeechRecognizer.ERROR_SPEECH_TIMEOUT)){
       // Android may end a recognition segment with a usable partial phrase.
       // Commit it before restarting so a long pause does not discard speech.
       voiceTranscript.appendFinal(voicePartialText)
       voicePartialText=null
       publishVoicePreview()
       restartVoiceRecognitionSegment()
      }else{
       // A partial result can still be waiting outside the accumulator.
       // Preserve it, and avoid replacing a useful transcript with an error alert.
       val hasCapturedSpeech=voiceTranscript.value.isNotBlank()||!voicePartialText.isNullOrBlank()
       val message=if(hasCapturedSpeech)null else SpeechRecognitionErrorMessage.forError(error)
       finishVoiceInput(message)
      }
     }
    })
   }
   startVoiceRecognitionSegment()
  }catch(error:Throwable){
   finishVoiceInput("Voice recognition could not be started: ${error.message?:error.javaClass.simpleName}")
  }
 }

 private fun isCurrentVoiceRecognitionSession(sessionId:Long,recognizer:SpeechRecognizer):Boolean =
  voiceSessionId==sessionId&&voiceSessionGuard.isCurrent(sessionId)&&
   speechRecognizer===recognizer&&voiceRecognitionActive

 private fun startVoiceRecognitionSegment(){
  val sessionId=voiceSessionId?:return
  if(!voiceSessionGuard.isCurrent(sessionId)||!voiceRecognitionActive||voiceStopRequested||pendingVoice==null)return
  val recognizer=speechRecognizer?:return
  val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
   .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
   .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)

  if(voiceUseCustomAudio&&Build.VERSION.SDK_INT>=33){
   val source=runCatching{VoiceAudioSource.create(this)}.getOrElse{error->
    Log.w("LanternVoice","custom processed audio source unavailable; using system recognizer input: ${error.message}")
    voiceUseCustomAudio=false
    null
   }
   if(source!=null){
    voiceAudioSource=source
    intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE,source.recognitionReadDescriptor)
     .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT,VoiceAudioSource.CHANNEL_COUNT)
     .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,VoiceAudioSource.ENCODING)
     .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,VoiceAudioSource.SAMPLE_RATE)
     .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION,RecognizerIntent.EXTRA_AUDIO_SOURCE)
    try{
     recognizer.startListening(intent)
     // Keep the read end alive until the recognition session is finished.
     // SpeechRecognizer queues this request before dispatching it to the
     // service, so startListening returning does not mean the Binder hand-off
     // has consumed the descriptor. Segment cleanup closes it after the
     // recognizer ends or when the session is stopped.
     voiceAudioJob=source.pump(lifecycleScope){error->
      runOnUiThread{
       if(isCurrentVoiceRecognitionSession(sessionId,recognizer)&&!voiceStopRequested){
        Log.e("LanternVoice","microphone pipeline stopped: ${error.message}",error)
        finishVoiceInput("The microphone input stopped unexpectedly. Any recognised words have been kept.")
       }
      }
     }
     return
    }catch(error:Throwable){
     Log.w("LanternVoice","recognizer rejected app-provided audio; falling back to managed microphone: ${error.message}")
     source.closeRecognitionDescriptor()
     source.stopCapture()
     voiceAudioSource=null
     voiceUseCustomAudio=false
    }
   }
  }

  intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,60_000L)
  recognizer.startListening(intent)
 }

 private fun handleVoiceRecognitionEnd(){
  if(!voiceRecognitionActive)return
  voiceTranscript.appendFinal(voicePartialText)
  voicePartialText=null
  publishVoicePreview()
  if(voiceStopRequested){
   finishVoiceInput()
  }else{
   restartVoiceRecognitionSegment()
  }
 }

 private fun restartVoiceRecognitionSegment(){
  val sessionId=voiceSessionId?:return
  if(!voiceSessionGuard.isCurrent(sessionId)||!voiceRecognitionActive||voiceStopRequested||pendingVoice==null)return
  voiceAudioSource?.stopCapture()
  voiceAudioSource?.closeRecognitionDescriptor()
  voiceAudioSource=null
  voiceAudioJob?.cancel()
  voiceAudioJob=null
  voiceRestartJob?.cancel()
  voiceRestartJob=lifecycleScope.launch{
   delay(200)
   if(voiceSessionId==sessionId&&voiceSessionGuard.isCurrent(sessionId)&&voiceRecognitionActive&&!voiceStopRequested){
    runCatching{startVoiceRecognitionSegment()}.onFailure{
     finishVoiceInput("Voice recognition could not continue: ${it.message?:it.javaClass.simpleName}")
    }
   }
  }
 }

 fun stopVoiceInput(){
  if(!voiceRecognitionActive||voiceStopRequested)return
  voiceStopRequested=true
  announce("Stopping voice input. Lantern is keeping the speech captured so far.")
  // For segmented app-provided audio, EOF closes the open-ended audio session.
  voiceAudioSource?.stopCapture()
  voiceAudioJob?.cancel()
  runCatching{speechRecognizer?.stopListening()}
  voiceFinishJob?.cancel()
  voiceFinishJob=lifecycleScope.launch{
   // A broken recognizer must not leave the microphone owned indefinitely.
   // This is a stop-finalisation bound, not a recording-duration limit.
   delay(8_000)
   finishVoiceInput()
  }
 }

 private fun finishVoiceInput(message:String?=null){
  if(!voiceRecognitionActive&&pendingVoice==null)return
  voiceStopRequested=true
  voiceSessionId?.let{voiceSessionGuard.release(it)}
  voiceSessionId=null
  voiceFinishJob?.cancel()
  voiceFinishJob=null
  voiceRestartJob?.cancel()
  voiceRestartJob=null
  voiceAudioSource?.stopCapture()
  voiceAudioSource?.closeRecognitionDescriptor()
  voiceAudioSource=null
  voiceAudioJob?.cancel()
  voiceAudioJob=null
  runCatching{speechRecognizer?.destroy()}
  speechRecognizer=null
  val callback=pendingVoice
  pendingVoice=null
  pendingVoicePreview=null
  voiceRecognitionActive=false
  onVoiceInputState?.invoke(false)
  voiceTranscript.appendFinal(voicePartialText)
  voicePartialText=null
  val captured=voiceTranscript.value
  if(captured.isNotBlank()){
   callback?.invoke(captured)
   if(message!=null)announce(message)
  }else{
   if(callback!=null)announce(message?: "No speech was recognised. Nothing was added to the message.")
  }
  voiceStopRequested=false
 }

 fun ensureNotificationPermissionIfNeeded(){
  if(Build.VERSION.SDK_INT>=33&&!notificationPermissionPrompted&&ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
   notificationPermissionPrompted=true
   runCatching{notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)}
  }
 }
 fun requestAudioRecording(){
  if(isRecordingAudioFlag){stopWavRecording();return}
  if(pendingAudioRecord){
   announce("An audio recording request is already waiting for microphone permission.")
   return
  }
  if(voiceRecognitionActive||pendingVoice!=null){
   announce("Finish or cancel voice input before starting an audio recording.")
   return
  }
  stopSpeak()
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){
   beginWavRecording()
  }else{
   pendingAudioRecord=true
   announce("Lantern needs microphone permission to record audio.")
   microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
  }
 }
 private fun beginWavRecording(){
  if(isRecordingAudioFlag)return
  val sampleRate=16000
  val channelConfig=AudioFormat.CHANNEL_IN_MONO
  val audioFormat=AudioFormat.ENCODING_PCM_16BIT
  val minBuf=audioRecordBufferSizeOrNull(
   AudioRecord.getMinBufferSize(sampleRate,channelConfig,audioFormat)
  )
  if(minBuf==null){
   announce("Audio recording is not supported by this device with the selected audio format.")
   return
  }
  val recorder=try{
   AudioRecord(MediaRecorder.AudioSource.MIC,sampleRate,channelConfig,audioFormat,minBuf*2)
  }catch(e:SecurityException){
   onPermissionIssue?.invoke("Microphone permission is required to record audio.")
   return
  }
  if(recorder.state!=AudioRecord.STATE_INITIALIZED){
   recorder.release()
   announce("Unable to initialize audio recorder.")
   return
  }
  isRecordingAudioFlag=true
  onAudioRecordingState?.invoke(true)
  playCue("start")
  announce("Recording audio clip. Tap Stop Recording when finished.")
  audioRecordJob=lifecycleScope.launch(Dispatchers.IO){
   val pcmOut=ByteArrayOutputStream()
   val buf=ByteArray(minBuf)
   val maxPcmBytes=sampleRate*2*60 // 60s max at 16kHz 16-bit mono
   var readErrorCode:Int?=null
   try{
    delay(450)
    if(!shouldStartAudioCapture(isActive,isRecordingAudioFlag))return@launch
    recorder.startRecording()
    while(isActive&&isRecordingAudioFlag&&pcmOut.size()<maxPcmBytes){
     val read=recorder.read(buf,0,minOf(buf.size,maxPcmBytes-pcmOut.size()))
     when(val outcome=classifyAudioRecordReadResult(read)){
      is AudioRecordReadOutcome.Data -> pcmOut.write(buf,0,outcome.bytesRead)
      AudioRecordReadOutcome.NoData -> delay(10)
      is AudioRecordReadOutcome.Error -> {
       readErrorCode=outcome.code
       break
      }
     }
    }
   }catch(_:Exception){
   }finally{
    isRecordingAudioFlag=false
    runCatching{recorder.stop()}
    runCatching{recorder.release()}
    val pcmBytes=pcmOut.toByteArray()
    withContext(Dispatchers.Main){
     onAudioRecordingState?.invoke(false)
     if(pcmBytes.isEmpty()){
      if(readErrorCode!=null)announce("The microphone became unavailable. No audio was recorded.")
      else announce("No audio was recorded.")
     }else{
      if(readErrorCode!=null)announce("The microphone became unavailable. Attaching the audio captured so far.")
      val wavBytes=buildWavBytes(pcmBytes,sampleRate,1,16)
      val b64=Base64.encodeToString(wavBytes,Base64.NO_WRAP)
      val secs=((pcmBytes.size.toDouble()/(sampleRate*2))+0.5).toInt().coerceAtLeast(1)
      playCue("done")
      onAudioClip?.invoke(b64,secs)
     }
    }
   }
  }
 }
 fun stopWavRecording(){
  isRecordingAudioFlag=false
 }
 private fun buildWavBytes(pcm:ByteArray,sampleRate:Int,channels:Int,bitsPerSample:Int):ByteArray{
  val byteRate=sampleRate*channels*bitsPerSample/8
  val blockAlign=(channels*bitsPerSample/8).toShort()
  val header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
  header.put("RIFF".toByteArray(Charsets.US_ASCII))
  header.putInt(36+pcm.size)
  header.put("WAVE".toByteArray(Charsets.US_ASCII))
  header.put("fmt ".toByteArray(Charsets.US_ASCII))
  header.putInt(16)
  header.putShort(1.toShort())
  header.putShort(channels.toShort())
  header.putInt(sampleRate)
  header.putInt(byteRate)
  header.putShort(blockAlign)
  header.putShort(bitsPerSample.toShort())
  header.put("data".toByteArray(Charsets.US_ASCII))
  header.putInt(pcm.size)
  return header.array()+pcm
 }
 internal fun readAttachmentBytes(reference:StoredAttachmentReference):ByteArray =
  attachmentStore.readBytes(reference.relativePath,reference.sha256,reference.byteSize)
 internal fun readAttachmentBase64(reference:StoredAttachmentReference):String =
  attachmentStore.readBase64(reference.relativePath,reference.sha256,reference.byteSize)
 fun requestNetworkScan(action:()->Unit){if(android.os.Build.VERSION.SDK_INT<33||ContextCompat.checkSelfPermission(this,Manifest.permission.NEARBY_WIFI_DEVICES)==PackageManager.PERMISSION_GRANTED)action()else{pendingScan=action;announce("Lantern needs nearby devices permission to scan your Wi-Fi network.");wifiPermission.launch(Manifest.permission.NEARBY_WIFI_DEVICES)}}
 fun openCamera(prompt:String?=null)=requestCamera(prompt)
 fun playCue(kind:String){if(!getSharedPreferences("settings",0).getBoolean("audio_cues",true))return;runCatching{toneGenerator.startTone(when(kind){"photo"->ToneGenerator.TONE_PROP_BEEP;"start"->ToneGenerator.TONE_PROP_PROMPT;else->ToneGenerator.TONE_PROP_ACK},110)}}
 fun clearPhotoCache(){File(cacheDir,"images").deleteRecursively();cacheDir.listFiles()?.filter{it.name.startsWith("quick_photo_")}?.forEach{it.delete()}}
 fun maxPhotosPerTurn():Int = RamSaverPolicy.normalizeMaxImages(getSharedPreferences("settings",0).getInt("max_images_per_turn",RamSaverPolicy.DEFAULT_MAX_IMAGES))
 fun launchGallery(maxPhotos:Int){
  val remaining=maxPhotos.coerceIn(0,RamSaverPolicy.DEFAULT_MAX_IMAGES)
  if(remaining==0){announce("The photo limit for this message has already been reached.");return}
  pendingGalleryMaxPhotos=remaining
  gallery.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
 }
  private fun deleteCameraTempPhoto(uri:Uri){
   if(uri.scheme!="file")return
   val path=uri.path?:return
   val file=CameraTempPhotoPolicy.resolveManagedFile(cacheDir,File(path))?:return
   runCatching{
    if(file.exists()&&!file.delete())throw IllegalStateException("Temporary camera image could not be deleted")
   }.onFailure{Log.w("LanternPhotoFlow","Could not remove temporary camera image: ${it.message}")}
  }

  fun process(uri:Uri,quick:Boolean=false,vibrateAttachment:Boolean=true){
   lifecycleScope.launch{
    onImageBatchState?.invoke(true,1)
    try{
     val result=withContext(Dispatchers.IO){
      try{runCatching{imageDecodePermit.withPermit{encodeImage(uri)}}}
      finally{deleteCameraTempPhoto(uri)}
     }
     result.onSuccess{encoded->
      Log.i("LanternPhotoFlow","image_encoded chars=${encoded.length} quick=$quick")
      if(vibrateAttachment){playCue("photo");vibratePhoto()}
      if(quick)onQuickImage?.invoke(encoded)else onImage?.invoke(encoded)
     }.onFailure{error->
      Log.e("LanternPhotoFlow","image_decode_failed type=${error.javaClass.simpleName} message=${error.message}")
      announce("Could not load image: ${error.message}")
     }
    }finally{
     onImageBatchState?.invoke(false,1)
    }
   }
  }

  fun processBatch(uris:List<Uri>,vibrateAttachment:Boolean=true,maxPhotos:Int=maxPhotosPerTurn()){
   // Apply both the configured cap and the remaining slots before decoding.
   // Discarded camera temp files are cleaned up too, so they cannot accumulate.
   val allowed=minOf(maxPhotosPerTurn(),maxPhotos.coerceIn(0,RamSaverPolicy.DEFAULT_MAX_IMAGES))
   val selected=uris.take(allowed)
   if(selected.isEmpty()){
    lifecycleScope.launch(Dispatchers.IO){uris.forEach(::deleteCameraTempPhoto)}
    if(uris.isNotEmpty())announce("The photo limit for this message has already been reached.")
    return
   }
   lifecycleScope.launch{
    onImageBatchState?.invoke(true,selected.size)
    try {
     val results=withContext(Dispatchers.IO){
      try{
       selected.map{uri->runCatching{imageDecodePermit.withPermit{encodeImage(uri)}}}
      }finally{
       uris.forEach(::deleteCameraTempPhoto)
      }
     }
     val encoded=results.mapNotNull{it.getOrNull()}
     results.filter{it.isFailure}.forEach{error->announce("Could not load a photo: ${error.exceptionOrNull()?.message?:"image unavailable"}")}
     if(encoded.isNotEmpty()){
      if(vibrateAttachment){playCue("photo");vibratePhoto()}
      onImages?.invoke(encoded)
     }
     if(uris.size>selected.size)announce("Only the first ${selected.size} selected photos were prepared to stay within this message's photo limit.")
    } finally { onImageBatchState?.invoke(false,selected.size) }
   }
  }

  fun processSharedImages(uris:List<Uri>){
   val maximum=maxPhotosPerTurn()
   val selected=uris.take(maximum)
   if(selected.isEmpty())return
   lifecycleScope.launch{
    onImageBatchState?.invoke(true,selected.size)
    try{
     val results=withContext(Dispatchers.IO){
      selected.map{uri->runCatching{imageDecodePermit.withPermit{encodeImage(uri)}}}
     }
     val encoded=results.mapNotNull{it.getOrNull()}
     results.filter{it.isFailure}.forEach{error->announce("Could not load a shared photo: ${error.exceptionOrNull()?.message?:"image unavailable"}")}
     if(encoded.isNotEmpty()){
      // ACTION_SEND is an exported entry point. Treat supplied images as
      // attachments only; never forward them to a configured inference server
      // until the user explicitly activates Send in the chat composer.
      playCue("photo");vibratePhoto();onImages?.invoke(encoded)
     }
     if(uris.size>selected.size)announce("Only the first ${selected.size} shared photos were prepared to stay within this message's photo limit.")
    }finally{
     onImageBatchState?.invoke(false,selected.size)
    }
   }
  }

  private fun encodeImage(uri:Uri):String{
   val preferences=getSharedPreferences("settings",0)
   val legacyDimension=if(preferences.getBoolean("ultra_low_ram",false))512 else RamSaverPolicy.DEFAULT_IMAGE_MAX_DIMENSION
   val target=RamSaverPolicy.normalizeImageDimension(preferences.getInt("image_max_dimension",legacyDimension))
   val jpegQuality=RamSaverPolicy.normalizeJpegQuality(preferences.getInt("image_jpeg_quality",RamSaverPolicy.DEFAULT_JPEG_QUALITY))
   val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
   val boundsInput=openImageInput(uri)?:error("Unable to open image")
   boundsInput.use{BitmapFactory.decodeStream(it,null,bounds)}
   require(bounds.outWidth>0&&bounds.outHeight>0){"Unsupported or empty image"}
   var sample=1
   while(maxOf(bounds.outWidth,bounds.outHeight)/sample>target)sample*=2
   val decoded=openImageInput(uri)?.use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888})}?:error("Unable to decode image")
   try{
    val scale=minOf(1f,target.toFloat()/maxOf(decoded.width,decoded.height))
    val width=(decoded.width*scale).toInt().coerceAtLeast(1);val height=(decoded.height*scale).toInt().coerceAtLeast(1)
    val outputBitmap=Bitmap.createBitmap(width,height,Bitmap.Config.RGB_565)
    try{
     val canvas=android.graphics.Canvas(outputBitmap);canvas.drawColor(android.graphics.Color.WHITE)
     canvas.drawBitmap(decoded,null,android.graphics.Rect(0,0,width,height),android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
     val output=ByteArrayOutputStream()
     val compressed=outputBitmap.compress(Bitmap.CompressFormat.JPEG,jpegQuality,output)
     val jpegBytes=requireEncodedJpeg(compressed,output.toByteArray())
     return Base64.encodeToString(jpegBytes,Base64.NO_WRAP)
    }finally{outputBitmap.recycle()}
   }finally{decoded.recycle()}
  }

  private fun openImageInput(uri:Uri):InputStream? = if(uri.scheme=="file") uri.path?.let(::File)?.takeIf{it.isFile}?.inputStream() else contentResolver.openInputStream(uri)
 fun speak(text:String){
  if(!isTtsReady){
   if(ttsInitializationError){onTtsError?.invoke();return}
   queuedSpeech=text
   onSpeakingState?.invoke(true)
   return
  }
  speakReady(text)
 }
 private fun maxTtsChunkLength():Int = runCatching{TextToSpeech.getMaxSpeechInputLength()}.getOrDefault(3200).coerceIn(1000,3500)
 private fun enqueueSplitChunks(raw:String){
  val clean=raw.replace(Regex("[`*#_]"),"").trim()
  if(clean.isBlank())return
  val limit=maxTtsChunkLength()
  var rest=clean
  while(rest.length>limit){
   val cut=rest.lastIndexOf('.',limit).takeIf{it>=limit/3}?:rest.lastIndexOf(' ',limit).coerceAtLeast(limit/3)
   ttsQueue.addLast(rest.substring(0,cut+1).trim())
   rest=rest.substring(cut+1).trimStart()
  }
  if(rest.isNotBlank())ttsQueue.addLast(rest)
 }
 private fun speakReady(text:String){stopSpeak();enqueueSplitChunks(text);pumpTtsQueue()}
 fun startStreamingSpeech(){stopSpeak();streamSessionOpen=true}
 fun enqueueStreamingSentence(sentence:String){
  if(ttsInitializationError)return
  enqueueSplitChunks(sentence)
  if(!isQueueActive)pumpTtsQueue()
 }
 fun finishStreamingSpeech(){
  if(!streamSessionOpen)return
  streamSessionOpen=false
  if(!isQueueActive&&ttsQueue.isEmpty()){
   onSpeakingState?.invoke(false)
   onTtsFinished?.invoke()
  }
 }
 private fun pumpTtsQueue(){
  if(!isTtsReady||isQueueActive)return
  val next=ttsQueue.removeFirstOrNull()
  if(next==null){
   if(!streamSessionOpen){onSpeakingState?.invoke(false);onTtsFinished?.invoke()}
   return
  }
  isQueueActive=true
  onSpeakingState?.invoke(true)
  val id="lantern-tts-${++utteranceSequence}"
  activeUtteranceId=id
  activeUtteranceText=next
  val result=tts.speak(next,TextToSpeech.QUEUE_FLUSH,Bundle(),id)
  if(result==TextToSpeech.ERROR){
   Log.e("LanternTTS","speak request rejected id=$id result=$result requested=${getSharedPreferences("settings",0).getString("tts_engine",null)?:"system-default"} systemDefault=${tts.defaultEngine}")
   activeUtteranceId=null
   activeUtteranceText=null
   ttsQueue.clear()
   isQueueActive=false
   isTtsReady=false
   ttsInitializationError=true
   Log.e("LanternTTS","speech paused after TextToSpeech.speak returned ERROR; selected engine restart is required")
   onSpeakingState?.invoke(false)
   onTtsError?.invoke()
  }
 }
 fun stopSpeak(){
  queuedSpeech=null
  ttsQueue.clear()
  isQueueActive=false
  streamSessionOpen=false
  activeUtteranceId=null
  activeUtteranceText=null
  if(::tts.isInitialized)tts.stop()
  onSpeakingState?.invoke(false)
 }
 fun speechRate(rate:Float){speechRateValue=rate;if(isTtsReady)tts.setSpeechRate(rate)}
  fun cancelHandsFreePending(){handsFreeJob?.cancel();handsFreeJob=null}
 fun announce(message:String){window.decorView.announceForAccessibility(message)}
 fun clearVoiceInputSettingsRequired(){voiceInputSettingsRequired=false}
 fun openVoiceInputSettings(){
  voiceInputSettingsRequired=false
  runCatching{startActivity(Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS))}
   .onFailure{onPermissionIssue?.invoke("Android could not open Voice Input settings. Open system Settings and search for Voice Input.")}
 }
  override fun onKeyDown(keyCode:Int,event:android.view.KeyEvent):Boolean{if(keyCode==android.view.KeyEvent.KEYCODE_VOLUME_DOWN&&event.repeatCount==0&&::tts.isInitialized&&tts.isSpeaking&&getSharedPreferences("settings",0).getBoolean("volume_down_voice",true)){stopSpeak();onHandsFreeVoice?.let{callback->requestVoice(callback)};return true};return super.onKeyDown(keyCode,event)}
 fun openAppSettings(){startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))}
  override fun onDestroy(){
   handsFreeJob?.cancel()
   voiceSessionId?.let{voiceSessionGuard.release(it)}
   voiceSessionId=null
   voiceSessionGuard.invalidate()
   voiceRestartJob?.cancel()
   voiceFinishJob?.cancel()
   voiceAudioJob?.cancel()
   voiceAudioSource?.stopCapture()
   voiceAudioSource?.closeRecognitionDescriptor()
   voiceAudioSource=null
   runCatching{speechRecognizer?.cancel()}
   runCatching{speechRecognizer?.destroy()}
   speechRecognizer=null
   pendingVoice=null
   pendingAudioRecord=false
   voiceRecognitionActive=false
   onVoiceInputState?.invoke(false)
   isRecordingAudioFlag=false
   audioRecordJob?.cancel()
   activeStreamingCall?.cancel()
   activeStreamingCall=null
   LanternForegroundService.sync(this,false,false)
   // Invalidate any TTS callback already queued on a binder/main thread before
   // releasing the engine and the Activity-owned speech state.
   ttsGeneration++
   queuedSpeech=null
   ttsQueue.clear()
   activeUtteranceId=null
   activeUtteranceText=null
   isQueueActive=false
   streamSessionOpen=false
   if(::tts.isInitialized){tts.stop();tts.shutdown()}
   toneGenerator.release()
   super.onDestroy()
  }
}
private enum class LanternScreen { CHAT, HISTORY, SERVER_SETUP, SAVED_SERVERS, SELECT_MODEL, SETTINGS, CAMERA_SETTINGS, TTS, TTS_VOICE, PROMPTS, BACKUP, FOCUS_ASSIST, VOICE_SETTINGS, ASSISTANT_SETTINGS, OLLAMA_SETTINGS, LM_STUDIO_SETTINGS, KOBOLDCPP_SETTINGS, RAM_SAVER }
private fun validateSettingsBackup(json:JSONObject,allowedKeys:Set<String>){
 val keys=json.keys().asSequence().toList()
 val serverSettingKeys=keys.filter{it.startsWith("server_settings_")}
 val recognized=keys.filter{it in allowedKeys||it=="history"||it=="history_times"||it in serverSettingKeys}
 require(recognized.isNotEmpty()){"This file does not contain Lantern backup data."}

 val history=json.opt("history")
 require(history==null||history is JSONObject){"Backup history data is invalid."}
 if(history is JSONObject){
  val titles=history.keys()
  while(titles.hasNext()){
   val title=titles.next()
   val entry=history.opt(title)
   val turns=when(entry){
    is JSONArray->entry
    is JSONObject->{
     require(entry.opt("title")==null||entry.opt("title") is String) {
      "Backup history entry '$title' has an invalid title."
     }
     entry.opt("turns") as? JSONArray
      ?:throw IllegalArgumentException("Backup history entry '$title' has no valid turns array.")
    }
    else->throw IllegalArgumentException("Backup history entry '$title' is invalid.")
   }
   for(index in 0 until turns.length()){
    val turn=turns.opt(index) as? JSONObject
     ?:throw IllegalArgumentException("Backup history entry '$title' contains an invalid turn.")
    require((turn.opt("user")==null||turn.opt("user") is String)&&
      (turn.opt("answer")==null||turn.opt("answer") is String)) {
      "Backup history entry '$title' contains invalid message text."
    }
    require((turn.opt("tokens")==null||turn.opt("tokens") is Number)&&
      (turn.opt("speed")==null||turn.opt("speed") is Number)) {
      "Backup history entry '$title' contains invalid response statistics."
    }
    val images=turn.opt("images")
    require(images==null||images is JSONArray){"Backup history entry '$title' has invalid image data."}
    if(images is JSONArray){
     for(imageIndex in 0 until images.length()){
      require(images.opt(imageIndex) is String) {
       "Backup history entry '$title' contains an invalid image attachment."
      }
     }
    }
    require(turn.opt("image")==null||turn.opt("image") is String) {
     "Backup history entry '$title' has invalid image data."
    }
   }
  }
 }

 val historyTimes=json.opt("history_times")
 require(historyTimes==null||historyTimes is JSONObject){"Backup history timestamps are invalid."}
 if(historyTimes is JSONObject){
  val timestamps=historyTimes.keys()
  while(timestamps.hasNext()){
   val title=timestamps.next()
   require(historyTimes.opt(title) is Number){"Backup timestamp for '$title' is invalid."}
  }
 }

 val serverSettingPattern=Regex("^server_settings_[A-Za-z0-9_-]+_(?:ollama_num_ctx|ollama_keep_alive|lmstudio_[A-Za-z0-9_-]+)$")
 serverSettingKeys.forEach{key->
  require(serverSettingPattern.matches(key)){"Backup contains an unsupported server-specific setting key."}
 }

 val stringKeys=setOf("url","model","key","saved_servers","system_prompt","selected_prompt","system_prompts","tts_engine","tts_voice","ollama_num_ctx","ollama_keep_alive")
 val booleanKeys=setOf("server_url_explicitly_configured","auto_start","auto_read","trim_context","omit_images","ultra_low_ram","show_image_previews","show_speed","speak_speed","show_ocr","keep_awake","audio_cues","camera_haptics","volume_shutter","single_image_openai","guided_focus_cues","focus_lock_haptic","focus_lock_speech","auto_torch_low_light","handsfree_loop","quick_chat","volume_down_voice","strip_think_tts","no_think_mode","stream_tts","combine_tts_screens")
 recognized.filter{it!="history"&&it!="history_times"}.forEach{key->
  val value=json.get(key)
  val valid=when{
   value===JSONObject.NULL->true
   key.startsWith("server_settings_")->value is String
   key in stringKeys->value is String
   key in booleanKeys->value is Boolean
   key in setOf("camera_countdown","context_turn_limit","image_max_dimension","image_jpeg_quality","max_images_per_turn")->value is Int
   key=="speech_rate"->value is Number
   else->false
  }
  require(valid){"Backup setting '$key' has the wrong data type."}
  when(key){
   "context_turn_limit"->require(value is Int && RamSaverPolicy.isSupportedContextTurnLimit(value)){"Backup context turn limit is not supported."}
   "image_max_dimension"->require(value is Int && RamSaverPolicy.isSupportedImageDimension(value)){"Backup image dimension is not supported."}
   "image_jpeg_quality"->require(value is Int && RamSaverPolicy.isSupportedJpegQuality(value)){"Backup JPEG quality is not supported."}
   "max_images_per_turn"->require(value is Int && value in 1..RamSaverPolicy.DEFAULT_MAX_IMAGES){"Backup photo limit is outside the supported range."}
  }
 }
}

private data class PromptPreset(val id:String,val title:String,val text:String,val isImported:Boolean=false)
private fun loadPromptPresets(prefs:android.content.SharedPreferences):List<PromptPreset>{
 val stored=runCatching{JSONArray(prefs.getString("system_prompts","[]"))}.getOrNull()
 val parsed=mutableListOf<PromptPreset>()
 val usedIds=mutableSetOf<String>()
 var idsChanged=false
 if(stored!=null){
  for(index in 0 until stored.length()){
   val item=stored.optJSONObject(index)
   if(item==null||item.opt("title") !is String||item.opt("text") !is String||
     (item.has("imported")&&item.opt("imported") !is Boolean)){
    idsChanged=true
    parsed+=PromptPreset(UUID.randomUUID().toString(),"Unavailable prompt ${index+1}","",true)
    continue
   }
   val savedId=item.optString("id").takeIf{it.isNotBlank()&&it!="null"}
   val id=if(savedId==null||!usedIds.add(savedId)){
    idsChanged=true
    UUID.randomUUID().toString().also{usedIds.add(it)}
   }else savedId
   parsed+=PromptPreset(id,item.optString("title"),item.optString("text"),item.optBoolean("imported",false))
  }
 }
 val result=parsed.ifEmpty{
  listOf(PromptPreset(UUID.randomUUID().toString(),"General",prefs.getString("system_prompt","Answer clearly and concisely in natural spoken language. Avoid heavy markdown and symbols.")?:"Answer clearly and concisely in natural spoken language. Avoid heavy markdown and symbols."))
 }
 if(idsChanged||parsed.isEmpty())savePromptPresets(prefs,result)
 return result
}
private fun loadSelectedPromptId(prefs:android.content.SharedPreferences,prompts:List<PromptPreset>):String{
 val saved=prefs.getString("selected_prompt","general")?:"general"
 if(prompts.any{it.id==saved})return saved
 val legacyIndex=saved.toIntOrNull()
 val selected=legacyIndex?.takeIf{it in prompts.indices}?.let{prompts[it]}?:prompts.first()
 prefs.edit().putString("selected_prompt",selected.id).apply()
 return selected.id
}
private fun savePromptPresets(prefs:android.content.SharedPreferences,prompts:List<PromptPreset>){val arr=JSONArray();prompts.forEach{arr.put(JSONObject().put("id",it.id).put("title",it.title).put("text",it.text).put("imported",it.isImported))};check(prefs.edit().putString("system_prompts",arr.toString()).commit()){"Prompt presets could not be saved."}}

private data class ThinkParseResult(val isThinking:Boolean,val visibleText:String,val thinkText:String)
private fun parseThink(text:String):ThinkParseResult{
 if(!text.contains("<think>",ignoreCase=true)&&!text.contains("</think>",ignoreCase=true)){
  return ThinkParseResult(false,text,"")
 }
 val thinkParts=mutableListOf<String>()
 val visibleBuilder=StringBuilder()
 var cursor=0
 var isThinking=false
 val lower=text.lowercase(Locale.ROOT)
 while(cursor<text.length){
  val openIdx=lower.indexOf("<think>",cursor)
  if(openIdx<0){
   visibleBuilder.append(text.substring(cursor))
   break
  }
  visibleBuilder.append(text.substring(cursor,openIdx))
  val contentStart=openIdx+7
  val closeIdx=lower.indexOf("</think>",contentStart)
  if(closeIdx<0){
   thinkParts.add(text.substring(contentStart).trim())
   isThinking=true
   break
  }
  thinkParts.add(text.substring(contentStart,closeIdx).trim())
  cursor=closeIdx+8
 }
 val visible=visibleBuilder.toString().trimStart('\r','\n')
 val think=thinkParts.filter{it.isNotBlank()}.joinToString("\n\n")
 return ThinkParseResult(isThinking,visible,think)
}
private fun stripThinkBlocks(text:String):String=parseThink(text).visibleText.trim()
private fun findSentenceBoundary(text:String):Int{
 val paragraph=text.indexOf("\n\n")
 var i=0
 while(i<text.length){
  val ch=text[i]
  if((ch=='.'||ch=='!'||ch=='?')&&(i+1<text.length&&text[i+1].isWhitespace())){
   return if(paragraph in 0 until i)paragraph+1 else i
  }
  i++
 }
 return if(paragraph>=0)paragraph+1 else -1
}

private fun normalizeServerUrl(raw:String):String=ServerUrlValidator.normalize(raw)

private fun serverDedupeKey(raw:String):String{
 val norm=normalizeServerUrl(raw)
 if(norm.isBlank())return ""
 return runCatching{
  val u=URI(norm)
  val scheme=(u.scheme?:"http").lowercase(Locale.ROOT)
  val host=(u.host?:norm).lowercase(Locale.ROOT)
  val port=if(u.port!=-1)u.port else if(scheme=="https")443 else 80
  val path=u.rawPath?.trimEnd('/').orEmpty()
  "$scheme://$host:$port$path"
 }.getOrDefault(norm.lowercase(Locale.ROOT))
}

private fun detectBackendType(base:String):String="API server"

private fun migrateServerSettings(prefs:android.content.SharedPreferences,oldBase:String,newBase:String){
 val oldPrefix=serverSettingsKey(oldBase)+"_"
 val newPrefix=serverSettingsKey(newBase)+"_"
 val editor=prefs.edit()
 prefs.all.forEach{(key,value)->
  if(key.startsWith(oldPrefix)&&value is String){
   val newKey=newPrefix+key.removePrefix(oldPrefix)
   if(!prefs.contains(newKey))editor.putString(newKey,value)
  }
 }
 editor.apply()
}
private fun lmStudioContextKey(base:String,model:String):String{
 val identity=model
 val encoded=Base64.encodeToString(identity.toByteArray(Charsets.UTF_8),Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
 return "${serverSettingsKey(base)}_lmstudio_${encoded}"
}
private fun serverSettingsKey(base:String):String{
 val identity=serverDedupeKey(base)
 val encoded=Base64.encodeToString(identity.toByteArray(Charsets.UTF_8),Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
 return "server_settings_${encoded}"
}



private fun defaultServerName(base:String,backend:String=detectBackendType(base)):String{
 val norm=normalizeServerUrl(base)
 val hostPort=runCatching{
  val u=URI(norm)
  val host=u.host?:norm
  if(u.port!=-1)"$host:${u.port}" else host
 }.getOrDefault(norm)
 return "$backend ($hostPort)"
}

private fun loadSavedServers(prefs:android.content.SharedPreferences):List<SavedServer>{
 val arr=runCatching{JSONArray(prefs.getString("saved_servers","[]"))}.getOrNull()?:return emptyList()
 var legacyCredentialsFound=false
 val list=(0 until arr.length()).mapNotNull{i->
  arr.optJSONObject(i)?.let{o->
   val b=normalizeServerUrl(o.optString("base"))
   if(b.isBlank())null else{
    val backend=o.optString("backend").ifBlank{detectBackendType(b)}
    val isCustom=o.optBoolean("custom",false)
    val name=o.optString("name").ifBlank{defaultServerName(b,backend)}
    val legacyProtocol=when(backend.lowercase(Locale.ROOT)){"ollama api"->"ollama";"openai-compatible api"->"openai";else->""}
    val legacyType=when(legacyProtocol){"ollama"->"ollama";"openai"->"openai_compatible";else->""}
    val storedCredential=o.optString("key")
    val credential=CredentialVault.decryptForRuntime(storedCredential,"saved server credential")
    if(storedCredential.isNotBlank()&&(!CredentialVault.isEncrypted(storedCredential)||credential.isBlank()))legacyCredentialsFound=true
    SavedServer(name=name,base=b,key=credential,backend=backend,isCustomName=isCustom,apiProtocol=o.optString("api_protocol").ifBlank{legacyProtocol},serverType=o.optString("server_type").ifBlank{legacyType})
   }
  }
 }
 val seen=mutableSetOf<String>()
 val unique=list.filter{seen.add(serverDedupeKey(it.base))}
 if(legacyCredentialsFound){
  // Migrate old plaintext saved-server keys immediately after parsing. The
  // helper writes encrypted credentials, while the in-memory list remains
  // plaintext only for the active process.
  saveSavedServers(prefs,unique)
 }
 return unique
}

private fun saveSavedServers(prefs:android.content.SharedPreferences,list:List<SavedServer>){
 val arr=JSONArray()
 list.forEach{s->
  arr.put(JSONObject().put("name",s.name).put("base",s.base).put("key",CredentialVault.encrypt(s.key)).put("backend",s.backend).put("custom",s.isCustomName).put("api_protocol",s.apiProtocol).put("server_type",s.serverType))
 }
 prefs.edit().putString("saved_servers",arr.toString()).apply()
}

private fun upsertSavedServer(list:List<SavedServer>,base:String,key:String,backend:String=detectBackendType(base),apiProtocol:String="",serverType:String=""):List<SavedServer>{
 val norm=normalizeServerUrl(base)
 if(norm.isBlank())return list
 val dedupe=serverDedupeKey(norm)
 val existingIndex=list.indexOfFirst{serverDedupeKey(it.base)==dedupe}
 return if(existingIndex>=0){
  val existing=list[existingIndex]
  val updated=existing.copy(
   base=norm,
   key=key.ifBlank{existing.key},
   backend=backend,
   apiProtocol=apiProtocol.ifBlank{existing.apiProtocol},
   serverType=serverType.ifBlank{existing.serverType},
   name=if(existing.isCustomName&&existing.name.isNotBlank())existing.name else defaultServerName(norm,backend)
  )
  list.toMutableList().apply{set(existingIndex,updated)}
 }else{
  listOf(SavedServer(name=defaultServerName(norm,backend),base=norm,key=key,backend=backend,isCustomName=false,apiProtocol=apiProtocol,serverType=serverType))+list
 }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun App(a:MainActivity){
 val ctx=LocalContext.current;val prefs=remember{ctx.getSharedPreferences("settings",0)}
 val initialSavedServers=remember{loadSavedServers(prefs)}
 val storedServerUrl=prefs.getString("url","").orEmpty()
 val storedServerUrlExplicit=prefs.getBoolean("server_url_explicitly_configured",false)
 val initialServerUrl=remember(storedServerUrl,storedServerUrlExplicit,initialSavedServers){
  ServerStartupPolicy.initialServerUrl(storedServerUrl,storedServerUrlExplicit,initialSavedServers.map{it.base})
 }
 var screen by remember{mutableStateOf(if(initialServerUrl.isBlank()&&!a.isIncomingShare)LanternScreen.SERVER_SETUP else LanternScreen.CHAT)}
 var base by remember{mutableStateOf(initialServerUrl)}
 var serverUrlExplicitlyConfigured by remember{mutableStateOf(storedServerUrlExplicit&&initialServerUrl.isNotBlank())}
 var model by remember{mutableStateOf(prefs.getString("model","")!!)};var key by remember{mutableStateOf(CredentialVault.readPreference(prefs,"key"))}
 var autoStart by remember{mutableStateOf(prefs.getBoolean("auto_start",false))};var autoRead by remember{mutableStateOf(prefs.getBoolean("auto_read",false))};var speechRate by remember{mutableFloatStateOf(prefs.getFloat("speech_rate",1f))};var systemPrompt by remember{mutableStateOf(prefs.getString("system_prompt","Answer clearly and concisely in natural spoken language. Avoid heavy markdown and symbols.")!!)}
 var cameraCountdown by remember{mutableIntStateOf(prefs.getInt("camera_countdown",0))};var cameraHaptics by remember{mutableStateOf(prefs.getBoolean("camera_haptics",true))};var volumeShutter by remember{mutableStateOf(prefs.getBoolean("volume_shutter",true))};var focusCues by remember{mutableStateOf(prefs.getBoolean("guided_focus_cues",true))};var focusHaptic by remember{mutableStateOf(prefs.getBoolean("focus_lock_haptic",true))};var focusSpeech by remember{mutableStateOf(prefs.getBoolean("focus_lock_speech",true))};var autoTorch by remember{mutableStateOf(prefs.getBoolean("auto_torch_low_light",false))};var handsfreeLoop by remember{mutableStateOf(prefs.getBoolean("handsfree_loop",false))};var quickChat by remember{mutableStateOf(prefs.getBoolean("quick_chat",false))};var volumeDownVoice by remember{mutableStateOf(prefs.getBoolean("volume_down_voice",true))};var ollamaContext by remember{mutableStateOf(prefs.getString("ollama_num_ctx","Auto")?:"Auto")};var ollamaKeepAlive by remember{mutableStateOf(prefs.getString("ollama_keep_alive","2h")?:"2h")};var koboldVersion by remember{mutableStateOf("")};var koboldDiagnostics by remember{mutableStateOf("")};var koboldDiagnosticsBusy by remember{mutableStateOf(false)};var lmStudioContext by remember{mutableStateOf("")};var lmStudioStatus by remember{mutableStateOf("")};var lmStudioBusy by remember{mutableStateOf(false)};var ramInfo by remember{mutableStateOf("")};var ramBusy by remember{mutableStateOf(false)}
 var prompts by remember{mutableStateOf(loadPromptPresets(prefs))};var promptTitle by remember{mutableStateOf("")};var promptDraft by remember{mutableStateOf("")};var promptImported by remember{mutableStateOf(false)};var editingPromptId by remember{mutableStateOf<String?>(null)};var selectedPrompt by remember{mutableStateOf(loadSelectedPromptId(prefs,prompts))};var ttsRefresh by remember{mutableIntStateOf(0)};var ttsReturnScreen by remember{mutableStateOf(LanternScreen.VOICE_SETTINGS)}
 var contextTurnLimit by remember{mutableIntStateOf(RamSaverPolicy.normalizeContextTurnLimit(prefs.getInt("context_turn_limit",if(prefs.getBoolean("trim_context",true))RamSaverPolicy.DEFAULT_CONTEXT_TURNS else 0)))};var imageMaxDimension by remember{mutableIntStateOf(RamSaverPolicy.normalizeImageDimension(prefs.getInt("image_max_dimension",if(prefs.getBoolean("ultra_low_ram",false))512 else RamSaverPolicy.DEFAULT_IMAGE_MAX_DIMENSION)))};var imageJpegQuality by remember{mutableIntStateOf(RamSaverPolicy.normalizeJpegQuality(prefs.getInt("image_jpeg_quality",RamSaverPolicy.DEFAULT_JPEG_QUALITY)))};var maxImagesPerTurn by remember{mutableIntStateOf(RamSaverPolicy.normalizeMaxImages(prefs.getInt("max_images_per_turn",RamSaverPolicy.DEFAULT_MAX_IMAGES)))};var showImagePreviews by remember{mutableStateOf(prefs.getBoolean("show_image_previews",true))};var omitImages by remember{mutableStateOf(prefs.getBoolean("omit_images",true))};var showSpeed by remember{mutableStateOf(prefs.getBoolean("show_speed",true))};var speakSpeed by remember{mutableStateOf(prefs.getBoolean("speak_speed",false))};var showOcr by remember{mutableStateOf(prefs.getBoolean("show_ocr",true))};var keepAwake by remember{mutableStateOf(prefs.getBoolean("keep_awake",true))};var audioCues by remember{mutableStateOf(prefs.getBoolean("audio_cues",true))};var singleImageOpenAi by remember{mutableStateOf(prefs.getBoolean("single_image_openai",false))}
 var stripThinkFromTts by remember{mutableStateOf(prefs.getBoolean("strip_think_tts",true))};var noThinkMode by remember{mutableStateOf(prefs.getBoolean("no_think_mode",false))};var streamTts by remember{mutableStateOf(prefs.getBoolean("stream_tts",true))};var includeChatHistoryBackup by remember{mutableStateOf(false)}
  var turns by remember{mutableStateOf(if(a.isIncomingShare)emptyList()else loadCurrentTurns(prefs))};var activeConversationId by remember{mutableStateOf<String?>(null)};var activeConversationSelection by remember{mutableIntStateOf(0)};var storedHistory by remember{mutableStateOf(emptyList<StoredConversationSummary>())};var imageBatchCount by remember{mutableIntStateOf(0)};var shareAutoRead by remember{mutableStateOf(a.initialImage!=null||a.initialImages.isNotEmpty())};var input by remember{mutableStateOf("")};var images by remember{mutableStateOf(emptyList<String>())};var attachedAudio by remember{mutableStateOf<String?>(null)};var attachedAudioSecs by remember{mutableIntStateOf(0)};var recordingAudio by remember{mutableStateOf(false)};var voiceInputActive by remember{mutableStateOf(false)};var servers by remember{mutableStateOf(listOf<Server>())};var savedServers by remember{mutableStateOf(initialSavedServers)};var models by remember{mutableStateOf(emptyList<ModelOption>())};var modelReturnScreen by remember{mutableStateOf(LanternScreen.SERVER_SETUP)};var scanning by remember{mutableStateOf(false)};var scanProgress by remember{mutableStateOf("")};var scanJob by remember{mutableStateOf<Job?>(null)};var testing by remember{mutableStateOf(false)};var serverStatus by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)};var speaking by remember{mutableStateOf(false)};var liveStatus by remember{mutableStateOf("")};var liveSpeed by remember{mutableStateOf("")};var requestError by remember{mutableStateOf<String?>(null)};var permissionIssue by remember{mutableStateOf<String?>(null)};var conn by remember{mutableStateOf<Call?>(null)};var work by remember{mutableStateOf<Job?>(null)};var activePointerUpdate by remember{mutableStateOf<Job?>(null)};var livenessJob by remember{mutableStateOf<Job?>(null)};var reconnectJob by remember{mutableStateOf<Job?>(null)};var disconnected by remember{mutableStateOf(false)};var finalizingTurn by remember{mutableStateOf(false)};var reconnectRequiresUserAction by remember{mutableStateOf(false)};var deviceIdleMode by remember{mutableStateOf(isDeviceIdleMode(ctx))};var lowPowerStandbyRestricted by remember{mutableStateOf(isLowPowerStandbyRestrictingApp(ctx))};var connectionBanner by remember{mutableStateOf("")};var networkAvailable by remember{mutableStateOf(isDefaultNetworkAvailable(ctx))};var reconnectTrigger by remember{mutableIntStateOf(0)};var lastReconnectFailureMessage by remember{mutableStateOf("")};var connectionAttemptId by remember{mutableIntStateOf(0)};val activeRequestCancellation=remember{java.util.concurrent.atomic.AtomicReference<java.util.concurrent.atomic.AtomicBoolean?>(null)};var menuIndex by remember{mutableIntStateOf(-1)}
 fun announce(text:String){a.announce(text)}
  fun saveSettings(){prefs.edit().putString("url",base).putBoolean("server_url_explicitly_configured",serverUrlExplicitlyConfigured).putString("model",model).putString("key",CredentialVault.encrypt(key)).putBoolean("auto_start",autoStart).putBoolean("auto_read",autoRead).putFloat("speech_rate",speechRate).putString("system_prompt",systemPrompt).putBoolean("trim_context",contextTurnLimit>0).putInt("context_turn_limit",contextTurnLimit).putBoolean("omit_images",omitImages).putBoolean("ultra_low_ram",imageMaxDimension<=512).putInt("image_max_dimension",imageMaxDimension).putInt("image_jpeg_quality",imageJpegQuality).putInt("max_images_per_turn",maxImagesPerTurn).putBoolean("show_image_previews",showImagePreviews).putBoolean("show_speed",showSpeed).putBoolean("speak_speed",speakSpeed).putBoolean("show_ocr",showOcr).putBoolean("keep_awake",keepAwake).putBoolean("audio_cues",audioCues).putInt("camera_countdown",cameraCountdown).putBoolean("camera_haptics",cameraHaptics).putBoolean("volume_shutter",volumeShutter).putBoolean("single_image_openai",singleImageOpenAi).putBoolean("guided_focus_cues",focusCues).putBoolean("focus_lock_haptic",focusHaptic).putBoolean("focus_lock_speech",focusSpeech).putBoolean("auto_torch_low_light",autoTorch).putBoolean("handsfree_loop",handsfreeLoop).putBoolean("quick_chat",quickChat).putBoolean("volume_down_voice",volumeDownVoice).putString("selected_prompt",selectedPrompt).putBoolean("strip_think_tts",stripThinkFromTts).putBoolean("no_think_mode",noThinkMode).putBoolean("stream_tts",streamTts).apply()}
  fun saveHistory(){if(turns.isEmpty())return;val title=turns.first().user.lineSequence().first().take(48).ifBlank{"New chat"};val arr=JSONArray();turns.forEach{t->val attached=t.images.ifEmpty{t.image?.let(::listOf).orEmpty()};val hasImages=attached.isNotEmpty()||t.imageReferences.isNotEmpty();val userLabel=buildString{append(t.user);if(omitImages&&hasImages)append(" [Photo attached]");if(t.audio!=null||t.audioReference!=null)append(" [Audio attached]")};val item=JSONObject().put("user",userLabel).put("answer",t.answer).put("tokens",t.tokenCount).put("speed",t.speedTps);if(!omitImages&&attached.isNotEmpty())item.put("images",JSONArray(attached));arr.put(item)};val history=runCatching{JSONObject(prefs.getString("history","{}"))}.getOrDefault(JSONObject());val times=runCatching{JSONObject(prefs.getString("history_times","{}"))}.getOrDefault(JSONObject());history.put(title,arr);times.put(title,System.currentTimeMillis());prefs.edit().putString("history",history.toString()).putString("history_times",times.toString()).putString("current_chat",arr.toString()).apply()}
 fun activeApiProtocol():String=savedServers.firstOrNull{serverDedupeKey(it.base)==serverDedupeKey(base)}?.apiProtocol.orEmpty()
 fun activeServerType():String=savedServers.firstOrNull{serverDedupeKey(it.base)==serverDedupeKey(base)}?.serverType.orEmpty()
 fun saveActiveOllamaSettings(){
  if(activeServerType()!="ollama"||base.isBlank())return
  val prefix=serverSettingsKey(base)
  prefs.edit().putString("${prefix}_ollama_num_ctx",ollamaContext).putString("${prefix}_ollama_keep_alive",ollamaKeepAlive).apply()
 }
 fun saveActiveLmStudioSettings(){
  if(activeServerType()!="lm_studio"||base.isBlank()||model.isBlank())return
  prefs.edit().putString(lmStudioContextKey(base,model),lmStudioContext).apply()
 }
 fun activeServerDisplayName():String{
  val dedupe=serverDedupeKey(base)
  return savedServers.firstOrNull{serverDedupeKey(it.base)==dedupe}?.name?:detectBackendType(base)
 }
 fun connectAndLoadModels(targetUrl:String=base,targetKey:String=key,navigateOnSuccess:Boolean=false,fromScreen:LanternScreen=screen,knownProtocol:String="",knownServerType:String="",userInitiated:Boolean=true){
  val norm=normalizeServerUrl(targetUrl)
  if(norm.isBlank()){announce("Enter a valid HTTP or HTTPS server URL without credentials, query parameters or fragments.");return}
  if(userInitiated)serverUrlExplicitlyConfigured=true
  val attempt=++connectionAttemptId
  base=norm;key=targetKey;saveSettings()
  reconnectRequiresUserAction=false
  lastReconnectFailureMessage=""
  testing=true
  a.lifecycleScope.launch(Dispatchers.IO){
   val savedServer=savedServers.firstOrNull{serverDedupeKey(it.base)==serverDedupeKey(norm)}
   val protocolHint=knownProtocol.ifBlank{savedServer?.apiProtocol.orEmpty()}
   Log.i("LanternNetwork","connect start serverTypeHint=${knownServerType.ifBlank{savedServer?.serverType.orEmpty()}.ifBlank{"unknown"}} protocolHint=${protocolHint.ifBlank{"auto"}}")
   val result=runCatching{fetchModels(norm,targetKey,protocolHint,knownServerType.ifBlank{savedServer?.serverType.orEmpty()})}
   withContext(Dispatchers.Main){
    if(attempt!=connectionAttemptId)return@withContext
    testing=false
    result.onSuccess{fetched->
     Log.i("LanternNetwork","connect success type=${fetched.serverType} protocol=${fetched.apiProtocol} models=${fetched.models.size} ready=${fetched.models.count{it.isDownloaded}}")
     koboldVersion=if(fetched.serverType=="koboldcpp")fetched.serverVersion else ""
     models=fetched.models
     val settingsPrefix=serverSettingsKey(norm)
     if(fetched.apiProtocol=="ollama"){
      val legacyContext=prefs.getString("ollama_num_ctx","Auto")?:"Auto"
      val legacyKeepAlive=prefs.getString("ollama_keep_alive","2h")?:"2h"
      val migrated=!prefs.contains("${settingsPrefix}_ollama_num_ctx")&&!prefs.contains("${settingsPrefix}_ollama_keep_alive")
      ollamaContext=prefs.getString("${settingsPrefix}_ollama_num_ctx",if(migrated)legacyContext else "Auto")?:"Auto"
      ollamaKeepAlive=prefs.getString("${settingsPrefix}_ollama_keep_alive",if(migrated)legacyKeepAlive else "2h")?:"2h"
      if(migrated)prefs.edit().putString("${settingsPrefix}_ollama_num_ctx",ollamaContext).putString("${settingsPrefix}_ollama_keep_alive",ollamaKeepAlive).apply()
     }
     val protocolLabel=when(fetched.serverType){"ollama"->"Ollama API";"lm_studio"->"LM Studio";"koboldcpp"->"KoboldCpp";else->"OpenAI-compatible API"}
      val updatedSaved=upsertSavedServer(savedServers,norm,targetKey,protocolLabel,fetched.apiProtocol,fetched.serverType)
     savedServers=updatedSaved
     saveSavedServers(prefs,updatedSaved)
     val ready=fetched.models.filter{it.isDownloaded}
     val serverLabel=updatedSaved.firstOrNull{serverDedupeKey(it.base)==serverDedupeKey(norm)}?.name?:detectBackendType(norm)
     if(fetched.models.isEmpty()){
      serverStatus="Server found, but no models are currently available."+fetched.serverDetails.takeIf{it.isNotBlank()}?.let{" $it."}.orEmpty()
     }else{
      if(model.isBlank()||ready.none{it.id==model}){model=ready.firstOrNull()?.id?:""}
      if(fetched.serverType=="lm_studio")lmStudioContext=prefs.getString(lmStudioContextKey(norm,model),"")?:""
      val runtimeSummary=when{
       fetched.apiProtocol=="ollama"->buildString{
        if(fetched.serverVersion.isNotBlank())append(", Ollama ").append(fetched.serverVersion)
        if(fetched.runningModels.isNotEmpty())append(", ").append(fetched.runningModels.size).append(" currently running")
       }
       fetched.serverDetails.isNotBlank()->", "+fetched.serverDetails
       else->""
      }
      serverStatus=if(fetched.serverType=="lm_studio"&&ready.isEmpty())"Connected to LM Studio. ${fetched.models.size} installed language models found; none are loaded yet. Open LM Studio Model Settings to load one." else "Connected to $serverLabel, ${ready.size} ${if(ready.size==1)"model" else "models"} available$runtimeSummary."
      if(navigateOnSuccess){
       modelReturnScreen=fromScreen
       screen=if(fetched.serverType=="lm_studio"&&ready.isEmpty())LanternScreen.LM_STUDIO_SETTINGS else LanternScreen.SELECT_MODEL
      }
     }
     disconnected=false;connectionBanner="";lastReconnectFailureMessage=""
     saveSettings()
     announce(serverStatus)
    }.onFailure{err->
     Log.e("LanternNetwork","connect failed: ${err.message}",err)
     models=emptyList()
     val disposition=ReconnectPolicy.outcomeForFailure(err)
     disconnected=true
     reconnectRequiresUserAction=disposition==ReconnectAttemptOutcome.WAIT_FOR_USER
     val detail=err.message?:err.javaClass.simpleName
     val message=if(reconnectRequiresUserAction){
      "The server responded but needs attention: $detail. Automatic retries are paused. Review Server Setup, check the server URL or API key, then test the connection."
     }else{
      "Could not reach the configured server: $detail. Lantern will retry automatically when the network and server are available. Your messages will not be resent automatically."
     }
     serverStatus=message
     connectionBanner=message
     saveSettings()
     if(lastReconnectFailureMessage!=message){
      lastReconnectFailureMessage=message
      announce(message)
     }
     reconnectTrigger++
    }
   }
  }
 }
 fun triggerDisconnect(message:String,shouldAnnounce:Boolean=true){
  livenessJob?.cancel();livenessJob=null
  conn?.cancel();a.activeStreamingCall?.cancel()
  if(busy){finalizingTurn=true;liveSpeed="";liveStatus="Connection lost; saving the partial reply…"}
  LanternForegroundService.sync(a,false,speaking)
  disconnected=true;connectionBanner=message;serverStatus=message
  if(shouldAnnounce&&screen!=LanternScreen.CHAT)announce(message)
  reconnectTrigger++
 }
 suspend fun handleReconnected(newBase:String,detectedProtocol:String="",detectedServerType:String=""):ReconnectAttemptOutcome{
  val norm=normalizeServerUrl(newBase)
  if(norm.isBlank()){
   Log.w("LanternNetwork","Rejected invalid server URL during reconnect")
   return ReconnectAttemptOutcome.WAIT_FOR_USER
  }
  val activeBaseAtStart=base
  val oldDedupe=serverDedupeKey(activeBaseAtStart)
  val newDedupe=serverDedupeKey(norm)
  val protocolHint=detectedProtocol.ifBlank{
   savedServers.firstOrNull{serverDedupeKey(it.base)==newDedupe}?.apiProtocol
    ?:savedServers.firstOrNull{serverDedupeKey(it.base)==oldDedupe}?.apiProtocol.orEmpty()
  }
  val serverTypeHint=detectedServerType.ifBlank{
   savedServers.firstOrNull{serverDedupeKey(it.base)==newDedupe}?.serverType
    ?:savedServers.firstOrNull{serverDedupeKey(it.base)==oldDedupe}?.serverType.orEmpty()
  }
  // Credentials belong to an exact endpoint. Never carry a key across a DHCP
  // address change or to another listener merely because it uses the same port.
  val reconnectKey=ServerCredentialPolicy.resolve(
   norm,
   activeBaseAtStart,
   key,
   savedServers.map{it.base to it.key}
  )
  Log.i("LanternNetwork","reconnect attempt serverTypeHint=${serverTypeHint.ifBlank{"unknown"}} protocolHint=${protocolHint.ifBlank{"auto"}} authenticated=${reconnectKey.isNotBlank()}")
  val fetchResult=runCatching{fetchModels(norm,reconnectKey,protocolHint,serverTypeHint)}
  val fetched=fetchResult.getOrNull()
  return withContext(Dispatchers.Main){
   // A user-selected replacement endpoint supersedes this recovery attempt.
   if(normalizeServerUrl(base)!=norm)return@withContext ReconnectAttemptOutcome.STALE_SELECTION
   if(fetched==null){
    val failure=fetchResult.exceptionOrNull()?:IllegalStateException("Unknown provider error")
    val outcome=ReconnectPolicy.outcomeForFailure(failure)
    val message=if(outcome==ReconnectAttemptOutcome.WAIT_FOR_USER){
     "The server is responding but needs attention: ${failure.message?:failure.javaClass.simpleName}. Automatic retries are paused. Review Server Setup and test the URL or API key."
    }else{
     "The server is reachable but model discovery is temporarily unavailable: ${failure.message?:failure.javaClass.simpleName}. Lantern will retry with backoff."
    }
    Log.w("LanternNetwork",message,failure)
    serverStatus=message
    connectionBanner=message
    reconnectRequiresUserAction=outcome==ReconnectAttemptOutcome.WAIT_FOR_USER
    if(lastReconnectFailureMessage!=message){
     lastReconnectFailureMessage=message
     if(screen!=LanternScreen.CHAT)announce(message)
    }
    return@withContext outcome
   }

   if(norm!=base&&oldDedupe!=newDedupe){
    val oldEntry=savedServers.firstOrNull{serverDedupeKey(it.base)==oldDedupe}
    if(oldEntry!=null)migrateServerSettings(prefs,oldEntry.base,norm)
   }
   val refreshedBackend=when(fetched.serverType){
    "ollama"->"Ollama API"
    "lm_studio"->"LM Studio"
    "koboldcpp"->"KoboldCpp"
    "lantern_kb"->"LanternKB"
    "llama_cpp"->"llama.cpp"
    else->"OpenAI-compatible API"
   }
   savedServers=upsertSavedServer(savedServers,norm,reconnectKey,refreshedBackend,fetched.apiProtocol,fetched.serverType)
   saveSavedServers(prefs,savedServers)
   base=norm
   key=reconnectKey
   koboldVersion=if(fetched.serverType=="koboldcpp")fetched.serverVersion else ""
   models=fetched.models
   val ready=fetched.models.filter{it.isDownloaded}
   if(model.isBlank()||ready.none{it.id==model})model=ready.firstOrNull()?.id.orEmpty()
   saveSettings()
   disconnected=false
   reconnectRequiresUserAction=false
   connectionBanner=""
   lastReconnectFailureMessage=""
   serverStatus="Connected"+fetched.serverDetails.takeIf{it.isNotBlank()}?.let{". $it."}.orEmpty()
   Log.i("LanternNetwork","reconnect success type=${fetched.serverType} protocol=${fetched.apiProtocol} models=${fetched.models.size}")
   announce(serverStatus)
   ReconnectAttemptOutcome.CONNECTED
  }
 }
 fun reconnectNow(){
  if(base.isBlank())return
  if(busy||finalizingTurn){
   announce("Lantern is saving the interrupted reply. Reconnection will start automatically when saving finishes.")
   return
  }
  if(reconnectRequiresUserAction){
   screen=LanternScreen.SERVER_SETUP
   announce("Review the server URL or API key, then choose Test and Connect.")
   return
  }
  if(deviceIdleMode || lowPowerStandbyRestricted){
   announce(
    if(deviceIdleMode) {
     "Android battery idle mode is restricting network activity. Lantern will retry when the device leaves idle mode."
    } else {
     "Android Low Power Standby is restricting network activity. Lantern will retry when the device becomes interactive or the restriction is lifted."
    }
   )
   return
  }
  if(!networkAvailable){
   announce("No active network connection")
   return
  }
  if(!disconnected)return
  announce("Retrying connection")
  reconnectTrigger++
 }
 fun cancelScan(){
  val running=scanJob
  if(running==null&&!scanning)return
  scanJob=null
  scanning=false
  scanProgress=""
  serverStatus="Scan cancelled."
  running?.cancel()
  announce("Network scan cancelled. Any servers already found remain available.")
 }
 fun scan(){
  if(scanning){announce("A network scan is already running.");return}
  scanning=true
  scanProgress="Preparing local network discovery…"
  serverStatus="Scanning local Wi-Fi network…"
  Log.i("LanternDiscovery","manual scan requested")
  val task=a.lifecycleScope.launch(Dispatchers.IO,start=CoroutineStart.LAZY){
   val ownJob=currentCoroutineContext()[Job]
   val startedAt=System.currentTimeMillis()
   try{
    val found=discover(ctx){completed,total,percent->
     withContext(Dispatchers.Main){
      if(scanning){
       scanProgress="Checked $completed of $total network endpoints."
       announce("Network scan progress: $percent percent. $completed of $total endpoints checked.")
      }
     }
    }
    val elapsedMs=System.currentTimeMillis()-startedAt
    withContext(NonCancellable+Dispatchers.Main){
     if(scanJob===ownJob){
      Log.i("LanternDiscovery","manual scan completed elapsedMs=$elapsedMs compatibleServers=${found.size} candidates=${found.joinToString(","){it.base}} failed=false")
      servers=found
      scanning=false
      scanProgress=""
      if(found.isNotEmpty()){
       var updated=savedServers
       found.forEach{server->
        val dedupe=serverDedupeKey(server.base)
        if(updated.any{serverDedupeKey(it.base)==dedupe}){
         updated=upsertSavedServer(updated,server.base,"",server.name,server.apiProtocol,server.serverType)
        }
       }
       if(updated!=savedServers){savedServers=updated;saveSavedServers(prefs,updated)}
      }
      serverStatus=if(found.isEmpty())"No compatible servers found on this Wi-Fi network." else "Found ${found.size} compatible servers."
      announce(serverStatus)
      scanJob=null
     }
    }
   }catch(cancelled:CancellationException){
    withContext(NonCancellable+Dispatchers.Main){
     if(scanJob===ownJob){
      scanning=false
      scanProgress=""
      serverStatus="Scan cancelled."
      announce("Network scan cancelled. Any servers already found remain available.")
      scanJob=null
     }
    }
   }catch(error:Throwable){
    val elapsedMs=System.currentTimeMillis()-startedAt
    Log.e("LanternDiscovery","manual scan failed after ${elapsedMs}ms: ${error.message}",error)
    withContext(NonCancellable+Dispatchers.Main){
     if(scanJob===ownJob){
      scanning=false
      scanProgress=""
      serverStatus="Network scan failed: ${error.message?:error.javaClass.simpleName}"
      announce(serverStatus)
      scanJob=null
     }
    }
   }
  }
  scanJob=task
  task.start()
 }
 fun useServer(server:Server){
  val credential=ServerCredentialPolicy.resolve(
   server.base,
   base,
   key,
   savedServers.map{it.base to it.key}
  )
  connectAndLoadModels(server.base,credential,navigateOnSuccess=true,fromScreen=LanternScreen.SERVER_SETUP,knownProtocol=server.apiProtocol,knownServerType=server.serverType)
 }
 fun send(){
   if(!busy&&disconnected){
    announce("Lantern is reconnecting to the configured server. Wait for it to reconnect before sending another message.")
    return
   }
   if(!busy&&activeServerType()=="lm_studio"&&models.none{it.id==model&&it.isDownloaded}){announce("The selected LM Studio model is not loaded. Open LM Studio Model Settings and load it before chatting.");return}
   if(!busy&&models.none{it.id==model&&it.isDownloaded}){announce("No available model is selected. Connect to a server and select an available model before chatting.");return}
   if(busy&&finalizingTurn){
    announce("Lantern is finishing the save. The partial reply will be available before another message can be sent.")
    return
   }
   if(busy){
    finalizingTurn=true
    activeRequestCancellation.get()?.set(true)
    livenessJob?.cancel();livenessJob=null
    a.cancelHandsFreePending();a.stopSpeak()
    conn?.cancel();a.activeStreamingCall?.cancel()
    liveStatus="Stopping generation and saving the partial reply…"
    announce("Stopping generation and saving the partial reply.")
    LanternForegroundService.sync(a,false,false)
    return
   }
   if(imageBatchCount>0){announce("Please wait. Photos are still being prepared.");return}
   if(recordingAudio){a.stopWavRecording();return}
   Log.i("LanternPhotoFlow","send imageCount=${images.size} audioPresent=${attachedAudio!=null} textPresent=${input.isNotBlank()}")
   if(speaking)a.stopSpeak()
   if(input.isBlank()&&images.isEmpty()&&attachedAudio==null)return
   a.ensureNotificationPermissionIfNeeded()
   // A user-initiated turn supersedes any startup/history restore still in flight.
   activeConversationSelection++

   val prompt=input.trim()
   val attached=images.toList()
   val audioData=attachedAudio
   val previousTurns=turns.toList()
   val newTurn=Turn(prompt,"",attached.firstOrNull(),images=attached,audio=audioData)
   val requestTurns=previousTurns+newTurn
   val conversationIdAtSend=activeConversationId
   // Snapshot request configuration on the main thread. Later UI changes must
   // not redirect an in-flight request or its liveness probe.
   val requestBase=base
   val requestModel=model
   val requestKey=key
   val requestApiProtocol=activeApiProtocol()
   val requestServerType=activeServerType()
   val requestSystemPrompt=systemPrompt
   val requestPromptPresetId=selectedPrompt
   val requestContextTurnLimit=contextTurnLimit
   val requestNoThinkMode=noThinkMode
   val requestSingleImageOpenAi=singleImageOpenAi
   val requestOllamaContext=ollamaContext
   val requestOllamaKeepAlive=ollamaKeepAlive
   val pendingActivePointerUpdate=activePointerUpdate
   input=""
   images=emptyList()
   attachedAudio=null
   attachedAudioSecs=0
   requestError=null
   turns=requestTurns
   busy=true
   finalizingTurn=false
   liveStatus=if(attached.isNotEmpty())"Analyzing image…" else if(audioData!=null)"Analyzing audio…" else "Working…"
   liveSpeed=""
   val started=System.currentTimeMillis()
   var firstToken=0L
   val userCancelledRequest=java.util.concurrent.atomic.AtomicBoolean(false)
   activeRequestCancellation.set(userCancelledRequest)
   if(audioCues)a.playCue("start")
   LanternForegroundService.sync(a,true,speaking)

   val useStreamingTts=(autoRead||shareAutoRead)&&streamTts
   if(useStreamingTts)a.startStreamingSpeech()
   var announcedThinking=false
   var spokenVisibleOffset=0
   var latestAssistantText=""
   var latestTokenCount=0
   var lastCheckpointLength=0
   var finalSpeedTps=0.0
   var requestFailure:String?=null


   work=a.lifecycleScope.launch(Dispatchers.IO){
    var succeeded=false
    var ioDisconnected=false
    var durableConversationId:String?=null
    try{
     // Make the user's turn durable before allowing cancellation to finish.
     // History switching/New Chat can cancel this job while it is waiting for a
     // preceding pointer reset; this section waits, then commits the user message
     // before the final assistant checkpoint runs.
     val conversationId=withContext(NonCancellable + Dispatchers.IO){
      // Wait for a preceding New Chat reset so its asynchronous clear cannot erase
      // the active pointer written by this message checkpoint.
      pendingActivePointerUpdate?.join()
      // Preserve any in-memory legacy turns before starting a new SQLite-backed chat.
      // Normally startup migration or history-open has already supplied this ID.
      val id=conversationIdAtSend?:java.util.UUID.randomUUID().toString()
      val titleSource=requestTurns.firstOrNull()?.user?:newTurn.user
      val conversationTitle=titleSource.lineSequence().firstOrNull().orEmpty().take(48).ifBlank{"New chat"}
      if(conversationIdAtSend==null&&previousTurns.isNotEmpty()){
       a.conversationRepository.saveConversation(
        StoredConversation(
         id=id,
         title=conversationTitle,
         createdAt=previousTurns.first().createdAt,
         updatedAt=System.currentTimeMillis(),
         systemPrompt=requestSystemPrompt,
         promptPresetId=requestPromptPresetId,
         turns=previousTurns.map{turn->
          StoredTurn(turn.user,turn.answer,turn.tokenCount,turn.speedTps,turn.images,turn.audio,turn.createdAt,turn.id,turn.imageReferences,turn.audioReference)
         }
        )
       )
      }
      // This transaction inserts the user turn and atomically selects its conversation.
      a.conversationRepository.checkpointNewTurn(
       conversationId=id,
       title=conversationTitle,
       createdAt=newTurn.createdAt,
       systemPrompt=requestSystemPrompt,
       promptPresetId=requestPromptPresetId,
       position=previousTurns.size,
       messageId=newTurn.id,
       userText=newTurn.user,
       images=newTurn.images,
       audio=newTurn.audio
      )
      id
     }
     durableConversationId=conversationId
     val lastStreamActivity = java.util.concurrent.atomic.AtomicLong(started)
     withContext(Dispatchers.Main){
      activeConversationId=conversationId
      livenessJob?.cancel()
      livenessJob=a.lifecycleScope.launch(Dispatchers.IO){
       var consecutiveFailures=0
       while(isActive&&busy){
        delay(StreamLivenessPolicy.PROBE_INTERVAL_MS)
        if(!busy)break
        val idleNow = isDeviceIdleMode(ctx)
        val lowPowerStandbyNow = isLowPowerStandbyRestrictingApp(ctx)
        if(!RuntimePowerPolicy.shouldProbeNetwork(idleNow, lowPowerStandbyNow)){
         // A deliberate power-state pause is not a failed server probe. Do not
         // carry an earlier failure streak across Doze/Low Power Standby.
         consecutiveFailures=StreamLivenessPolicy.nextConsecutiveFailures(
          currentFailures=consecutiveFailures,
          probeSucceeded=false,
          pausedForPower=true
         )
         withContext(Dispatchers.Main){
          deviceIdleMode=idleNow
          lowPowerStandbyRestricted=lowPowerStandbyNow
          if(busy)liveStatus=if(idleNow) {
           "Waiting for Android battery idle mode to end…"
          } else {
           "Waiting for Android Low Power Standby to be lifted or the device to become interactive…"
          }
         }
         continue
        }
        val idleForMs=System.currentTimeMillis()-lastStreamActivity.get()
        if(!StreamLivenessPolicy.shouldProbe(idleForMs)){
         consecutiveFailures=0
         if(firstToken==0L&&System.currentTimeMillis()-started>=15_000L){
          withContext(Dispatchers.Main){if(busy&&firstToken==0L&&liveStatus!="Model loading or analyzing…")liveStatus="Model loading or analyzing…"}
         }
         continue
        }
        val alive=try{
         checkServerLiveness(requestBase,requestKey,requestApiProtocol,requestServerType)
        }catch(error:Exception){
         if(error is CancellationException)throw error
         if(ReconnectPolicy.outcomeForFailure(error)==ReconnectAttemptOutcome.WAIT_FOR_USER){
          withContext(Dispatchers.Main){
           reconnectRequiresUserAction=true
           triggerDisconnect("The server's TLS certificate or HTTP protocol could not be verified: ${error.message?:error.javaClass.simpleName}. Review the server URL and certificate before reconnecting.")
          }
          break
         }
         false
        }
        consecutiveFailures=StreamLivenessPolicy.nextConsecutiveFailures(
         currentFailures=consecutiveFailures,
         probeSucceeded=alive
        )
        if(!alive && StreamLivenessPolicy.shouldDeclareDisconnected(consecutiveFailures)){
         withContext(Dispatchers.Main){
          triggerDisconnect("The server stopped responding during this request. The question and any partial reply are being saved; Lantern will not automatically resend it.")
         }
         break
        }
       }
      }

     }

     chat(requestBase,requestModel,requestKey,requestApiProtocol,requestTurns,requestSystemPrompt,requestContextTurnLimit,requestNoThinkMode,requestSingleImageOpenAi,requestOllamaContext,requestOllamaKeepAlive,{reference->a.readAttachmentBase64(reference)},{call->conn=call;a.activeStreamingCall=call;if(userCancelledRequest.get())call.cancel()},{lastStreamActivity.set(System.currentTimeMillis())},{piece->
      val checkpoint=withContext(Dispatchers.Main){
       if(firstToken==0L)firstToken=System.currentTimeMillis()
       val last=turns.lastOrNull()?.takeIf{it.id==newTurn.id}?:newTurn.copy(answer=latestAssistantText,tokenCount=latestTokenCount)
       val newAnswer=last.answer+piece
       val count=estimateTokens(newAnswer)
       if(turns.lastOrNull()?.id==newTurn.id)turns=turns.dropLast(1)+last.copy(answer=newAnswer,tokenCount=count)
       val parsed=parseThink(newAnswer)
       if(parsed.isThinking&&!announcedThinking){announcedThinking=true;liveStatus="Thinking…"}
       else if(!parsed.isThinking&&parsed.visibleText.isNotBlank()){
        liveStatus="Generating…"
        if(useStreamingTts){
         while(true){
          val pending=parsed.visibleText.substring(spokenVisibleOffset.coerceAtMost(parsed.visibleText.length))
          val boundary=findSentenceBoundary(pending)
          if(boundary<0)break
          val sentence=pending.substring(0,boundary+1).trim()
          spokenVisibleOffset+=boundary+1
          if(sentence.isNotBlank())a.enqueueStreamingSentence(sentence)
         }
        }
       }
       val secs=((System.currentTimeMillis()-started).coerceAtLeast(1))/1000.0
       liveSpeed=if(showSpeed)"${"%.1f".format(count/secs)} estimated tokens per second" else ""
       newAnswer to count
      }
      latestAssistantText=checkpoint.first
      latestTokenCount=checkpoint.second
      // Bound write frequency while ensuring a long response is regularly durable.
      if(latestAssistantText.length-lastCheckpointLength>=1024){
       a.conversationRepository.checkpointAssistantResponse(newTurn.id,latestAssistantText,latestTokenCount,0.0)
       lastCheckpointLength=latestAssistantText.length
      }
     })
     succeeded=true
    }catch(e:CancellationException){
     Log.i("LanternStorage","Generation cancelled; preserving the latest assistant checkpoint")
    }catch(e:IOException){
     // Defer UI work until after the final SQLite checkpoint. An Activity can
     // be destroyed while this coroutine is handling the network failure.
     ioDisconnected=!userCancelledRequest.get()
    }catch(e:Exception){
     // Do not suspend back to Main before the final checkpoint: lifecycle
     // cancellation during that dispatch must not skip the durable save.
     requestFailure=e.message?:e.toString()
    }

    val elapsedForSpeed=((System.currentTimeMillis()-(if(firstToken>0)firstToken else started)).coerceAtLeast(1))/1000.0
    finalSpeedTps=if(succeeded)latestTokenCount/elapsedForSpeed else 0.0
    val finalCheckpoint=withContext(NonCancellable + Dispatchers.IO){
     runCatching{
      a.conversationRepository.checkpointAssistantResponse(newTurn.id,latestAssistantText,latestTokenCount,finalSpeedTps)
     }
    }
    if(finalCheckpoint.isFailure){
     Log.e("LanternStorage","Final assistant checkpoint failed for message ${newTurn.id}",finalCheckpoint.exceptionOrNull())
    }
    val compactedTurns=if(finalCheckpoint.isSuccess)runCatching{
     durableConversationId?.let{id->a.conversationRepository.loadConversation(id)?.turns}
    }.onFailure{Log.w("LanternStorage","Could not reload file-backed turns after saving; keeping the current in-memory turns",it)}.getOrNull()else null

    withContext(Dispatchers.Main){
     if(compactedTurns!=null&&activeConversationId==durableConversationId&&turns.lastOrNull()?.id==newTurn.id&&turns.size==compactedTurns.size){
      turns=compactedTurns.map{stored->Turn(stored.user,stored.answer,stored.images.firstOrNull(),stored.tokenCount,stored.speedTps,stored.images,stored.audio,stored.id,stored.createdAt,stored.imageReferences,stored.audioReference)}
     }
     // Clear the process-owned call only when it is still this turn's call.
     // Android's dataSync timeout may already have cleared it in Application.
     if(a.activeStreamingCall===conn)a.activeStreamingCall=null
     conn=null
     if(finalCheckpoint.isFailure){
      requestError=requestError?: "The response could not be fully saved."
      // The request-error card is exposed as a polite live region.
     }
     if(ioDisconnected){
      if(useStreamingTts)a.stopSpeak()
      shareAutoRead=false
      val recoveryMessage=if(finalCheckpoint.isSuccess)
       "Connection lost during the response. Your question and partial reply were saved. Lantern did not automatically resend it. Reconnect, then choose whether to retry or continue."
      else
       "Connection lost during the response. Your question was saved, but Lantern could not confirm that the latest partial reply was saved. It was not automatically resent. Reconnect, then choose whether to retry or continue."
      // Keep one persistent, actionable live region: the connection banner
      // includes the Reconnect Now action. Avoid announcing a second error card
      // at the same time.
      requestError=null
      busy=false
      finalizingTurn=false
      liveSpeed=""
      liveStatus="Response interrupted; recovery needed"
      // Re-open recovery only after the final SQLite checkpoint above succeeds
      // or fails and the user is told which outcome occurred.
      triggerDisconnect(recoveryMessage)
     }
     if(!ioDisconnected){
      if(userCancelledRequest.get()){
       shareAutoRead=false
       if(finalCheckpoint.isSuccess){
        requestError=null
        liveStatus="Generation stopped; partial reply saved"
        announce("Generation stopped. The partial reply was saved.")
       }else{
        requestError="Generation stopped. Lantern could not confirm that the latest partial reply was saved."
        liveStatus="Generation stopped; save could not be confirmed"
        announce("Generation stopped, but the latest partial reply could not be confirmed as saved.")
       }
      }else if(requestFailure!=null){
       if(useStreamingTts)a.stopSpeak()
       requestError=requestFailure
       shareAutoRead=false
       liveStatus="Request failed"
       // The request-error card is exposed as a polite live region.
      }
      livenessJob?.cancel()
      livenessJob=null
      busy=false
      finalizingTurn=false
      liveSpeed=""
      if(succeeded){
       disconnected=false
       connectionBanner=""
       val last=turns.lastOrNull()?.takeIf{it.id==newTurn.id}
       if(last!=null)turns=turns.dropLast(1)+last.copy(speedTps=finalSpeedTps)
       liveStatus="Response complete"
       if(audioCues)a.playCue("done")
       saveHistory()
       val completed=turns.lastOrNull()?.takeIf{it.id==newTurn.id}
       if(useStreamingTts){
        shareAutoRead=false
        if(completed!=null){
         val finalVisible=if(stripThinkFromTts)parseThink(completed.answer).visibleText else completed.answer
         val tail=if(spokenVisibleOffset<finalVisible.length)finalVisible.substring(spokenVisibleOffset).trim() else ""
         if(tail.isNotBlank())a.enqueueStreamingSentence(tail)
         if(speakSpeed)a.enqueueStreamingSentence("${completed.tokenCount} estimated tokens, ${"%.1f".format(completed.speedTps)} tokens per second.")
        }
        a.finishStreamingSpeech()
       }else{
        announce("Response complete")
        if(autoRead||shareAutoRead){
         shareAutoRead=false
         completed?.answer?.takeIf{it.isNotBlank()}?.let{a.speak(spokenReply(completed,speakSpeed,stripThinkFromTts))}
        }
       }
      }else if(useStreamingTts){a.stopSpeak()}
      LanternForegroundService.sync(a,false,speaking)
     }
     if(activeRequestCancellation.get()===userCancelledRequest)activeRequestCancellation.set(null)
    }
   }
  }
 fun scanWithPermission(){a.requestNetworkScan{scan()}}
 fun openChat(){screen=LanternScreen.CHAT}
   LaunchedEffect(screen){
   if(screen!=LanternScreen.SERVER_SETUP&&scanning)cancelScan()
   if(screen!=LanternScreen.CHAT&&voiceInputActive)a.stopVoiceInput()
   if(screen==LanternScreen.HISTORY){
    storedHistory=withContext(Dispatchers.IO){a.conversationRepository.listConversations()}
   }
  }
  LaunchedEffect(Unit){
   val initialSelection=activeConversationSelection
   if(!a.isIncomingShare){
    val activeId=withContext(Dispatchers.IO){a.conversationRepository.getAppState("active_conversation_id")}
    if(!activeId.isNullOrBlank()){
     val restored=runCatching{withContext(Dispatchers.IO){a.conversationRepository.loadConversation(activeId)}}
     restored.onSuccess{conversation->
      if(conversation!=null){
       if(activeConversationSelection==initialSelection){
        turns=conversation.turns.map{stored->Turn(stored.user,stored.answer,stored.images.firstOrNull(),stored.tokenCount,stored.speedTps,stored.images,stored.audio,stored.id,stored.createdAt,stored.imageReferences,stored.audioReference)}
        activeConversationId=conversation.id
       }
       Log.i("LanternStorage","Restored active conversation id=${conversation.id} turns=${conversation.turns.size}")
      }else{
       Log.w("LanternStorage","Active conversation id was not found: $activeId")
        if(activeConversationSelection==initialSelection){
         activeConversationId=null
         val stalePointerCleanup = runCatching {
          withContext(Dispatchers.IO){
           a.conversationRepository.clearActiveConversationIfMatches(activeId)
          }
         }
         stalePointerCleanup.onFailure {
          Log.w("LanternStorage", "Could not clear a stale active conversation pointer", it)
         }
        }
      }
     }.onFailure{error->
      Log.e("LanternStorage","Could not restore active conversation; legacy in-memory state was retained",error)
      announce("The saved conversation could not be fully restored. Existing data has been left untouched.")
     }
    }
   }
  }
  LaunchedEffect(Unit){a.onPermissionIssue={permissionIssue=it};a.onAudioRecordingState={recordingAudio=it};a.onVoiceInputState={voiceInputActive=it};a.onAudioClip={b64,secs->attachedAudio=b64;attachedAudioSecs=secs;announce("Audio clip attached, $secs ${if(secs==1)"second" else "seconds"}")};a.onPromptImported={text->val item=PromptPreset(UUID.randomUUID().toString(),"Imported prompt",text,isImported=true);prompts=prompts+item;editingPromptId=item.id;promptTitle=item.title;promptDraft=item.text;promptImported=true;systemPrompt=text;selectedPrompt=item.id;savePromptPresets(prefs,prompts);saveSettings();screen=LanternScreen.PROMPTS;announce("Imported prompt, read-only")};a.onTtsCatalogChanged={ttsRefresh++};a.onTtsError={a.cancelHandsFreePending();permissionIssue="System text-to-speech could not start. Check that a TTS engine is installed and enabled."};if(a.ttsInitializationError)permissionIssue="System text-to-speech could not start. Check that a TTS engine is installed and enabled.";a.onTextFile={text->a.cancelHandsFreePending();input=if(input.isBlank())text else "$input\n\n$text";announce("Text file attached")};a.onSpeakingState={speaking=it};a.onHandsFreeVoice={text->a.cancelHandsFreePending();input=text;a.lifecycleScope.launch{delay(80);send()}};a.onTtsFinished={if(handsfreeLoop&&!busy){a.cancelHandsFreePending();a.handsFreeJob=a.lifecycleScope.launch{delay(1000);if(handsfreeLoop&&!busy)a.requestVoice{heard->a.handsFreeJob=null;if(heard.isBlank())announce("No speech recognized. Hands-free listening stopped.")else{input=heard;send()}}}}};a.speechRate(speechRate);a.onImageBatchState={loading,count->imageBatchCount=(imageBatchCount+(if(loading)count else -count)).coerceAtLeast(0)};a.onImages={encoded->val maximum=a.maxPhotosPerTurn();val accepted=encoded.take((maximum-images.size).coerceAtLeast(0));images=images+accepted;if(accepted.isNotEmpty())announce("${images.size} ${if(images.size==1)"photo" else "photos"} attached");if(accepted.size<encoded.size)announce("RAM Saver allows up to $maximum photos per message")};a.onImage={val maximum=a.maxPhotosPerTurn();if(images.size<maximum){images=images+it;announce("${images.size} ${if(images.size==1)"photo" else "photos"} attached")}else announce("RAM Saver allows up to $maximum photos per message")};a.onQuickImage={photo->Log.i("LanternPhotoFlow","quick_callback chars=${photo.length} promptPresent=${!a.quickPrompt.isNullOrBlank()}");a.cancelHandsFreePending();images=listOf(photo);input=a.quickPrompt?:"Describe what is shown in this image clearly and concisely, including any visible text, labels, or important details.";a.quickPrompt=null;a.lifecycleScope.launch{delay(50);send()}};a.onQuickImages={photos->a.cancelHandsFreePending();images=photos.take(a.maxPhotosPerTurn());input="Describe what is shown in these images clearly and concisely, including visible text, labels, and important details.";a.lifecycleScope.launch{delay(50);send()}};a.initialText?.let{input=it;a.initialText=null};a.initialImage?.let{a.process(it,false);a.initialImage=null};if(a.initialImages.isNotEmpty())a.processSharedImages(a.initialImages);a.initialImages=emptyList()
    if(ServerStartupPolicy.shouldClearPersistedUrl(storedServerUrl,storedServerUrlExplicit,initialSavedServers.map{it.base})){
     prefs.edit().remove("url").putBoolean("server_url_explicitly_configured",false).apply()
     Log.i("LanternNetwork","startup migration removed an unconfigured legacy or invalid server URL")
    }
    if(ServerStartupPolicy.shouldAutoConnect(base)){
     Log.i("LanternNetwork","startup auto-connect enabled for a previously configured server")
     connectAndLoadModels(base,key,navigateOnSuccess=false,userInitiated=false)
    }else{
     Log.i("LanternNetwork","startup connection suppressed: no server configured")
    }
   }
  LaunchedEffect(a.assistantLaunchVersion){
   if(a.assistantLaunchVersion>0){
    screen=LanternScreen.CHAT
    if(autoStart){
     a.requestVoice{heard->
      input=heard
      a.lifecycleScope.launch{delay(80);send()}
     }
    }else{
     announce("Lantern assistant ready. Use Voice input to speak, or type a message.")
    }
   }
  }
  LaunchedEffect(disconnected,networkAvailable,reconnectTrigger,base,key,busy,testing,reconnectRequiresUserAction,deviceIdleMode,lowPowerStandbyRestricted,connectionAttemptId,finalizingTurn){
   // Cancel the previous attempt before evaluating the new guard. Otherwise a
   // stale loop can survive when the endpoint reconnects or manual testing starts.
   reconnectJob?.cancel()
   val shouldReconnect=RuntimePowerPolicy.shouldAttemptAutomaticReconnect(disconnected,busy,finalizingTurn,testing,reconnectRequiresUserAction,deviceIdleMode,networkAvailable,base,lowPowerStandbyRestricted)
   if(!shouldReconnect){
    if(disconnected)Log.i("LanternReconnect","automatic reconnect paused reason=${when{
     base.isBlank()->"no_server_url"
     !networkAvailable->"no_default_network"
     deviceIdleMode->"device_idle"
     lowPowerStandbyRestricted->"low_power_standby"
     reconnectRequiresUserAction->"user_action_required"
     busy||finalizingTurn->"request_or_save_in_progress"
     testing->"manual_connection_test_in_progress"
     else->"policy_guard"
    }} networkAvailable=$networkAvailable deviceIdle=$deviceIdleMode lowPowerStandby=$lowPowerStandbyRestricted userActionRequired=$reconnectRequiresUserAction busy=$busy finalizing=$finalizingTurn testing=$testing")
    return@LaunchedEffect
   }
   Log.i("LanternReconnect","automatic reconnect loop started serverType=${activeServerType().ifBlank{"unknown"}}")

   // Snapshot the endpoint and credentials on Main. A network scan must never
   // redirect this loop to some other host merely because it answers on the
   // same port.
   val reconnectBase=base
   val reconnectKey=key
   val reconnectProtocol=activeApiProtocol()
   val reconnectServerType=activeServerType()
   val reconnectUri=runCatching{URI(ServerUrlValidator.normalize(reconnectBase))}.getOrNull()
   val reconnectHost=reconnectUri?.host.orEmpty()
   val reconnectPort=reconnectUri?.port?.takeIf{it in 1..65535}?:11434
   val isLocalEndpoint=ServerUrlValidator.isPrivateOrLocalHost(reconnectHost)

   reconnectJob=a.lifecycleScope.launch(Dispatchers.IO){
    var failures=0
    var lastSubnetScanAt=0L
    var lastAnnouncedCandidateKeys=emptySet<String>()
    while(isActive){
     val alive=try{
      checkServerLiveness(
       reconnectBase,
       reconnectKey,
       reconnectProtocol,
       reconnectServerType
      )
     }catch(error:Exception){
      if(error is CancellationException)throw error
      if(ReconnectPolicy.outcomeForFailure(error)==ReconnectAttemptOutcome.WAIT_FOR_USER){
       withContext(Dispatchers.Main){
        reconnectRequiresUserAction=true
        val message="Lantern cannot verify the server's TLS certificate or HTTP protocol: ${error.message?:error.javaClass.simpleName}. Review Server Setup before reconnecting."
        serverStatus=message
        connectionBanner=message
        if(lastReconnectFailureMessage!=message){
         lastReconnectFailureMessage=message
         announce(message)
        }
       }
       break
      }
      false
     }
     if(alive){
      when(handleReconnected(reconnectBase,reconnectProtocol,reconnectServerType)){
       ReconnectAttemptOutcome.CONNECTED,
       ReconnectAttemptOutcome.WAIT_FOR_USER,
       ReconnectAttemptOutcome.STALE_SELECTION->break
       ReconnectAttemptOutcome.RETRY->Unit
      }
     }

     val idleNow = isDeviceIdleMode(ctx)
     val lowPowerStandbyNow = isLowPowerStandbyRestrictingApp(ctx)
     if(idleNow || lowPowerStandbyNow){
      withContext(Dispatchers.Main){
       deviceIdleMode=idleNow
       lowPowerStandbyRestricted=lowPowerStandbyNow
      }
      break
     }
     failures++
     val now=System.currentTimeMillis()
     val elapsedSinceScan=if(lastSubnetScanAt==0L)Long.MAX_VALUE else now-lastSubnetScanAt
     if(
      isLocalEndpoint&&
      ReconnectPolicy.shouldRunSubnetDiscovery(failures,elapsedSinceScan)
     ){
      val found=discoverSinglePort(
       ctx,
       reconnectPort,
       reconnectServerType=="lm_studio"
      )
      lastSubnetScanAt=System.currentTimeMillis()
      if(found.isNotEmpty()){
       val candidateKeys=found.map{ServerUrlValidator.normalize(it.base)}.toSet()
       if(candidateKeys!=lastAnnouncedCandidateKeys){
        lastAnnouncedCandidateKeys=candidateKeys
        withContext(Dispatchers.Main){
         servers=found
         val message="The configured server is still unavailable. Found ${found.size} other compatible local server${if(found.size==1)"" else "s"}. Lantern has not switched servers automatically. Review Server Setup to choose one."
         connectionBanner=message
         serverStatus=message
         announce(message)
        }
       }else{
        withContext(Dispatchers.Main){servers=found}
       }
      }
     }
     delay(ReconnectPolicy.delayAfterFailureMs(failures))
    }
   }
  }
  DisposableEffect(Unit){
   val cm=ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
   var currentDefaultNetwork:Network?=null
   var validatedDefaultNetwork:Network?=null
   val cb=object:ConnectivityManager.NetworkCallback(){
    override fun onAvailable(network:Network){
     a.runOnUiThread{
      if(currentDefaultNetwork!=network){
       currentDefaultNetwork=network
       validatedDefaultNetwork=null
       networkAvailable=true
       // onAvailable also covers LAN-only networks that Android cannot
       // validate for Internet access.
       if(disconnected)reconnectTrigger++
      }else{
       networkAvailable=true
      }
     }
    }
    override fun onLost(network:Network){
     a.runOnUiThread{
      // Ignore loss of the previous default if Android has already delivered
      // the replacement default network.
      if(currentDefaultNetwork==network){
       currentDefaultNetwork=null
       validatedDefaultNetwork=null
       networkAvailable=false
       triggerDisconnect("Network connection lost. Lantern will retry when a network is available.")
      }
     }
    }
    override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){
     val validated=capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
     a.runOnUiThread{
      if(currentDefaultNetwork==network){
       if(validated&&validatedDefaultNetwork!=network){
        validatedDefaultNetwork=network
        // One retry when an existing captive/unvalidated network becomes
        // usable. Repeated capability updates must not reset backoff.
        if(disconnected)reconnectTrigger++
       }else if(!validated&&validatedDefaultNetwork==network){
        validatedDefaultNetwork=null
       }
      }
     }
    }
   }
   val idleReceiver=object:BroadcastReceiver(){
    override fun onReceive(context:Context?,intent:Intent?){
     val nowIdle=isDeviceIdleMode(ctx)
     val nowLowPowerStandby=isLowPowerStandbyRestrictingApp(ctx)
     val wasPowerRestricted=deviceIdleMode||lowPowerStandbyRestricted
     val nowPowerRestricted=nowIdle||nowLowPowerStandby
     deviceIdleMode=nowIdle
     lowPowerStandbyRestricted=nowLowPowerStandby
     if(nowPowerRestricted&&!wasPowerRestricted){
      if(disconnected){
       announce(
        if(nowIdle) "Android entered battery idle mode. Lantern has paused reconnect probes."
        else "Android Low Power Standby is restricting network activity. Lantern has paused reconnect probes."
       )
      }
     }else if(!nowPowerRestricted&&wasPowerRestricted&&disconnected&&networkAvailable){
      announce("Android power restrictions have lifted. Lantern is checking the configured server again.")
      reconnectTrigger++
     }
    }
   }
   var idleReceiverRegistered=false
   runCatching{
    ContextCompat.registerReceiver(
     ctx,
     idleReceiver,
     IntentFilter(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED).apply{
      addAction(Intent.ACTION_SCREEN_ON)
      addAction(Intent.ACTION_SCREEN_OFF)
      if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU){
       addAction(PowerManager.ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED)
      }
     },
     ContextCompat.RECEIVER_NOT_EXPORTED
    )
    idleReceiverRegistered=true
   }.onFailure{Log.w("LanternPower","Could not register device-idle callback: ${it.message}")}
   val lifecycleObserver=LifecycleEventObserver{_,event->
    if(event==Lifecycle.Event.ON_RESUME){
     val nowAvailable=isDefaultNetworkAvailable(ctx)
     networkAvailable=nowAvailable
     val nowIdle=isDeviceIdleMode(ctx)
     val nowLowPowerStandby=isLowPowerStandbyRestrictingApp(ctx)
     val wasPowerRestricted=deviceIdleMode||lowPowerStandbyRestricted
     val nowPowerRestricted=nowIdle||nowLowPowerStandby
     deviceIdleMode=nowIdle
     lowPowerStandbyRestricted=nowLowPowerStandby
     if(disconnected&&nowAvailable&&!nowPowerRestricted)reconnectTrigger++
     if(wasPowerRestricted&&!nowPowerRestricted&&disconnected&&nowAvailable){
      announce("Android power restrictions have lifted. Lantern is retrying the configured server.")
     }
    }
   }
   a.lifecycle.addObserver(lifecycleObserver)
   runCatching{cm.registerDefaultNetworkCallback(cb)}
    .onFailure{Log.w("LanternNetwork","Could not register default network callback: ${it.message}")}
   onDispose{
    a.lifecycle.removeObserver(lifecycleObserver)
    if(idleReceiverRegistered)runCatching{ctx.unregisterReceiver(idleReceiver)}
    runCatching{cm.unregisterNetworkCallback(cb)}
    livenessJob?.cancel()
    reconnectJob?.cancel()
    a.onPermissionIssue=null;a.onAudioClip=null;a.onAudioRecordingState=null;a.onVoiceInputState=null;a.onImages=null;a.onImageBatchState=null;a.onTextFile=null;a.onHandsFreeVoice=null;a.onTtsFinished=null;a.onPromptImported=null;a.onTtsCatalogChanged=null;a.onTtsError=null;a.onSpeakingState=null;a.onImage=null;a.onQuickImage=null;a.onQuickImages=null
   }
  }
  DisposableEffect(busy,speaking,finalizingTurn){
   LanternForegroundService.sync(a,busy&&!finalizingTurn,speaking)
   onDispose{}
  }
 DisposableEffect(screen){
  val protectSettings=screen==LanternScreen.SERVER_SETUP||screen==LanternScreen.SAVED_SERVERS
  if(protectSettings)a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
  onDispose{if(protectSettings)a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
 }
 DisposableEffect(busy,keepAwake){if(busy&&keepAwake)a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)else a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);onDispose{a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}}
  val title=when(screen){LanternScreen.CHAT->"Lantern";LanternScreen.HISTORY->"Chat History";LanternScreen.SERVER_SETUP->"Server Setup";LanternScreen.SAVED_SERVERS->"Saved Servers";LanternScreen.SELECT_MODEL->"Select Model";LanternScreen.SETTINGS->"Settings";LanternScreen.CAMERA_SETTINGS->"Camera Settings";LanternScreen.TTS->"TTS Engine";LanternScreen.TTS_VOICE->"Voice Selection";LanternScreen.PROMPTS->"System Prompts";LanternScreen.BACKUP->"Backup & Restore";LanternScreen.FOCUS_ASSIST->"Guided Focus & Vision Assistance";LanternScreen.VOICE_SETTINGS->"Speech & Accessibility";LanternScreen.ASSISTANT_SETTINGS->"Assistant & Audio";LanternScreen.OLLAMA_SETTINGS->"Ollama Model Memory";LanternScreen.LM_STUDIO_SETTINGS->"LM Studio Model Settings";LanternScreen.KOBOLDCPP_SETTINGS->"KoboldCpp Settings";LanternScreen.RAM_SAVER->"RAM Saver & Performance"}
 fun navigateBack(){
  screen=when(screen){
   LanternScreen.SAVED_SERVERS->LanternScreen.SERVER_SETUP
   LanternScreen.SELECT_MODEL->modelReturnScreen
   LanternScreen.TTS_VOICE->LanternScreen.TTS
   LanternScreen.TTS->ttsReturnScreen
   LanternScreen.CAMERA_SETTINGS,LanternScreen.PROMPTS,LanternScreen.BACKUP,LanternScreen.FOCUS_ASSIST,LanternScreen.VOICE_SETTINGS,LanternScreen.ASSISTANT_SETTINGS,LanternScreen.OLLAMA_SETTINGS,LanternScreen.LM_STUDIO_SETTINGS,LanternScreen.KOBOLDCPP_SETTINGS,LanternScreen.RAM_SAVER->LanternScreen.SETTINGS
   LanternScreen.HISTORY,LanternScreen.SERVER_SETUP,LanternScreen.SETTINGS->LanternScreen.CHAT
   LanternScreen.CHAT->LanternScreen.CHAT
  }
 }
 BackHandler(enabled=screen!=LanternScreen.CHAT){navigateBack()}
 Scaffold(topBar={TopAppBar(navigationIcon={if(screen!=LanternScreen.CHAT)IconButton(onClick={navigateBack()},modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Back"}){Icon(Icons.Default.ArrowBack,"Back")}},title={Text(title,fontWeight=FontWeight.SemiBold,modifier=Modifier.semantics{heading();paneTitle=title})},actions={if(screen==LanternScreen.CHAT){IconButton(onClick={
  val generationToFinish=work
  val precedingPointerUpdate=activePointerUpdate
  livenessJob?.cancel()
  livenessJob=null
  if(busy){
   conn?.cancel()
   a.activeStreamingCall?.cancel()
   busy=false
   liveStatus="Generation stopped"
   LanternForegroundService.sync(a,false,speaking)
  }
  generationToFinish?.cancel()
  saveHistory()
  turns=emptyList()
  activeConversationId=null
  activeConversationSelection++
  // Publish the reset job immediately. A subsequent Send captures and waits
  // for it, so it cannot publish a new active ID before the old generation
  // has completed its non-cancellable final checkpoint and the pointer is cleared.
  activePointerUpdate=a.lifecycleScope.launch(Dispatchers.IO){
   precedingPointerUpdate?.join()
   generationToFinish?.join()
   runCatching{a.conversationRepository.setAppState("active_conversation_id",null)}
    .onFailure{Log.e("LanternStorage","Could not clear active conversation pointer for New Chat",it)}
  }
  input=""
  images=emptyList()
  attachedAudio=null
  attachedAudioSecs=0
  requestError=null
  liveStatus=""
  liveSpeed=""
  prefs.edit().putString("current_chat","[]").apply()
  announce("New chat started")
},modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="New chat"}){Icon(Icons.Default.Add,"New chat")};IconButton(onClick={screen=LanternScreen.HISTORY},modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Chat history"}){Icon(Icons.Default.History,"History")};IconButton(onClick={screen=LanternScreen.SERVER_SETUP},modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Server setup"}){Icon(Icons.Default.Dns,"Server setup")};IconButton(onClick={screen=LanternScreen.SETTINGS},modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Settings"}){Icon(Icons.Default.Settings,"Settings")};IconButton(onClick={a.exportText=turns.joinToString("\n\n"){"You: ${it.user}\n\nLantern: ${it.answer}"};a.export.launch("lantern-chat.txt")},modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Export chat"}){Icon(Icons.Default.FileDownload,"Export")}}})}){padding->
  when(screen){
   LanternScreen.CHAT->ChatScreenContent(turns,input,{input=it},images,imageBatchCount,{images=it},attachedAudio,attachedAudioSecs,{attachedAudio=null;attachedAudioSecs=0},recordingAudio,voiceInputActive,connectionBanner,::reconnectNow,reconnectRequiresUserAction,busy,liveStatus,liveSpeed,showSpeed,showOcr,showImagePreviews,speakSpeed,stripThinkFromTts,quickChat,requestError,speaking,activeServerDisplayName(),model,{if(models.isNotEmpty()){modelReturnScreen=LanternScreen.CHAT;screen=LanternScreen.SELECT_MODEL}else{connectAndLoadModels(base,key,navigateOnSuccess=true,fromScreen=LanternScreen.CHAT)}},a,::send,{index->val selected=turns.getOrNull(index)?:return@ChatScreenContent;a.lifecycleScope.launch(Dispatchers.IO){val restored=runCatching{val restoredImages=selected.images.ifEmpty{selected.image?.let(::listOf).orEmpty()}+selected.imageReferences.map{a.readAttachmentBase64(it)};val restoredAudio=selected.audio?:selected.audioReference?.let{a.readAttachmentBase64(it)};restoredImages to restoredAudio};withContext(Dispatchers.Main){restored.onSuccess{(restoredImages,restoredAudio)->turns=turns.take(index);input=selected.user;images=restoredImages;attachedAudio=restoredAudio;requestError=null;send()}.onFailure{announce("Could not restore the selected attachments: ${it.message}")}}}},{index,instruction->val selected=turns.getOrNull(index)?:return@ChatScreenContent;turns=turns.take(index+1);images=emptyList();attachedAudio=null;input=instruction;requestError=null;send()},padding)
    LanternScreen.HISTORY -> {
     LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
     ) {
      if (storedHistory.isEmpty()) {
       item { Text("No saved conversations yet.") }
      }
      items(storedHistory, key = { it.id }) { entry ->
       Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
         Text(entry.title, style = MaterialTheme.typography.titleMedium)
         Text(
          java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.updatedAt)),
          style = MaterialTheme.typography.bodySmall
         )
         Text(
          "${entry.turnCount} ${if (entry.turnCount == 1) "message" else "messages"}",
          style = MaterialTheme.typography.bodySmall
         )
         Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
           onClick = {
            val selectionAtOpen = activeConversationSelection
            a.lifecycleScope.launch {
             // A history switch must not leave the previous conversation's
             // generation competing for the shared chat UI. Cancel it and
             // wait for its NonCancellable final SQLite checkpoint first.
             val generationToFinish = work
             if (busy) {
              livenessJob?.cancel()
              livenessJob = null
              conn?.cancel()
              a.activeStreamingCall?.cancel()
              busy = false
              liveStatus = "Generation stopped"
              LanternForegroundService.sync(a, false, speaking)
              generationToFinish?.cancel()
             }
             generationToFinish?.join()
             if (activeConversationSelection != selectionAtOpen) return@launch
             val loaded = withContext(Dispatchers.IO) {
              a.conversationRepository.loadConversation(entry.id)
             }
             if (activeConversationSelection != selectionAtOpen) return@launch
             if (loaded != null) {
              // Serialize pointer writes with New Chat and other history selections.
              activePointerUpdate?.join()
              if (activeConversationSelection != selectionAtOpen) return@launch
              var pointerWriteSucceeded = true
              val pointerWrite = a.lifecycleScope.launch(Dispatchers.IO) {
               runCatching {
                a.conversationRepository.setAppState("active_conversation_id", loaded.id)
               }.onFailure {
                pointerWriteSucceeded = false
                Log.e("LanternStorage", "Could not persist the selected history conversation", it)
               }
              }
              activePointerUpdate = pointerWrite
              pointerWrite.join()
              if (activeConversationSelection != selectionAtOpen) return@launch
              turns = loaded.turns.map { stored ->
               Turn(
                stored.user,
                stored.answer,
                stored.images.firstOrNull(),
                stored.tokenCount,
                stored.speedTps,
                stored.images,
                stored.audio,
                stored.id,
                stored.createdAt,
                stored.imageReferences,
                stored.audioReference
               )
              }
              activeConversationId = loaded.id
              activeConversationSelection++
              screen = LanternScreen.CHAT
              if (pointerWriteSucceeded) {
               announce("Conversation opened")
              } else {
               announce("Conversation opened, but Lantern could not save it as the active chat.")
              }
             } else {
              storedHistory = withContext(Dispatchers.IO) {
               a.conversationRepository.listConversations()
              }
              announce("Conversation could not be found")
             }
            }
           },
           modifier = Modifier.heightIn(min = 48.dp).semantics {
            contentDescription = "Open conversation ${entry.title}"
           }
          ) {
           Text("Open")
          }
          OutlinedButton(
           onClick = {
            a.lifecycleScope.launch {
             val selectionAtDelete = activeConversationSelection
             val wasActive = activeConversationId == entry.id
             val deleted = withContext(Dispatchers.IO) {
              a.conversationRepository.deleteConversation(entry.id)
             }
             if (deleted) {
              if (
               wasActive &&
               activeConversationId == entry.id &&
               activeConversationSelection == selectionAtDelete
              ) {
               activeConversationId = null
               activeConversationSelection++
               turns = emptyList()
               prefs.edit().putString("current_chat", "[]").apply()
              }
              storedHistory = withContext(Dispatchers.IO) {
               a.conversationRepository.listConversations()
              }
              announce("Conversation deleted")
             } else {
              announce("Conversation could not be deleted")
             }
            }
           },
           enabled = !busy || activeConversationId != entry.id,
           modifier = Modifier.heightIn(min = 48.dp).semantics {
            contentDescription = "Delete conversation ${entry.title}"
           }
          ) {
           Text("Delete")
          }
         }
        }
       }
      }
     }
    }
   LanternScreen.SERVER_SETUP->{
    var manualUrl by remember(base){mutableStateOf(base)}
    var manualKey by remember(key){mutableStateOf(key)}
    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
     Text("Discover a local server on Wi-Fi (Ollama 11434, Microsoft Foundry Local 5272, KoboldCpp 5001, llama.cpp 8080, LM Studio 1234) or enter its URL manually.")
     Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
      Button(onClick={scanWithPermission()},enabled=!scanning,modifier=Modifier.weight(1f).heightIn(min=52.dp).semantics{contentDescription="Scan local Wi-Fi network"}){Text(if(scanning)"Scanning…" else "Scan Network")}
      OutlinedButton(onClick={screen=LanternScreen.SAVED_SERVERS},modifier=Modifier.weight(1f).heightIn(min=52.dp).semantics{contentDescription="Open saved servers, ${savedServers.size} saved"}){Text("Saved Servers (${savedServers.size})")}
     }
     if(scanning){
      Text(scanProgress,Modifier.fillMaxWidth().semantics{liveRegion=LiveRegionMode.Polite})
      OutlinedButton(onClick={cancelScan()},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Cancel network scan"}){Text("Cancel Scan")}
     }
     OutlinedTextField(manualUrl,{nextUrl->
      if(ServerUrlValidator.normalize(nextUrl)!=ServerUrlValidator.normalize(manualUrl)){
       // Manual URL changes must not carry the previous server's API key.
       manualKey=""
      }
      manualUrl=nextUrl
     },modifier=Modifier.fillMaxWidth(),label={Text("Server URL including port")},placeholder={Text("http://192.168.1.20:11434")},singleLine=true)
     OutlinedTextField(
      manualKey,
      {manualKey=it},
      modifier=Modifier.fillMaxWidth(),
      label={Text("API key (optional)")},
      singleLine=true,
      visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation(),
      keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(
       keyboardType=androidx.compose.ui.text.input.KeyboardType.Password,
       autoCorrect=false
      )
     )
     val manualHost=runCatching{URI(ServerUrlValidator.normalize(manualUrl)).host.orEmpty()}.getOrDefault("")
     if(manualUrl.trim().startsWith("http://",ignoreCase=true)){
      val localHost=ServerUrlValidator.isPrivateOrLocalHost(manualHost)
      Text(
       if(localHost) "Security warning: this private-network HTTP connection is not encrypted. Prompts, attachments and any API key can be observed by devices able to monitor this network. Use only on a trusted LAN; HTTPS is safer."
       else "Security warning: Lantern blocks public HTTP endpoints because prompts and attachments would be unencrypted. Configure HTTPS. Bearer API keys are never sent to public HTTP hosts.",
       Modifier.fillMaxWidth().semantics{contentDescription=if(localHost) "Security warning. This private network HTTP connection is not encrypted. Prompts, attachments and any API key may be observed on this network." else "Security warning. Public HTTP is blocked because prompts and attachments would be unencrypted. Configure HTTPS."},
       color=MaterialTheme.colorScheme.error
      )
     }
     Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
      Button(onClick={connectAndLoadModels(manualUrl,manualKey,navigateOnSuccess=true,fromScreen=LanternScreen.SERVER_SETUP)},enabled=!testing,modifier=Modifier.weight(1f).heightIn(min=52.dp).semantics{contentDescription="Test connection and select model"}){Text(if(testing)"Connecting…" else "Test & Connect")}
      if(models.isNotEmpty()||model.isNotBlank()){
       OutlinedButton(onClick={modelReturnScreen=LanternScreen.SERVER_SETUP;screen=LanternScreen.SELECT_MODEL},modifier=Modifier.weight(1f).heightIn(min=52.dp).semantics{contentDescription="Change model"}){Text("Change Model")}
      }
     }
     if(serverStatus.isNotBlank())Text(serverStatus,Modifier.semantics{liveRegion=LiveRegionMode.Polite})
     if(servers.isNotEmpty()){
      Text("Discovered Servers",style=MaterialTheme.typography.titleMedium)
      servers.forEach{s->
       OutlinedButton(onClick={manualUrl=s.base;useServer(s)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).semantics{contentDescription="Connect to ${s.name} at ${s.base}"}){Text("${s.name} · ${s.base}")}
      }
     }
    }
   }
   LanternScreen.SAVED_SERVERS->{
    var renameTarget by remember{mutableStateOf<SavedServer?>(null)}
    var renameDraft by remember{mutableStateOf("")}
    val activeKey=serverDedupeKey(base)
    LazyColumn(Modifier.fillMaxSize().padding(padding),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
     if(savedServers.isEmpty())item{Text("No saved servers yet. Connect to a server in Server Setup to save it.")}
     items(savedServers,key={serverDedupeKey(it.base)}){s->
      val isActive=serverDedupeKey(s.base)==activeKey
      // Keep the server name/address as normal text nodes; the parent
      // card must not create a duplicate focus stop before its action buttons.
      Card(Modifier.fillMaxWidth()){
       Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
         Text(s.name,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
         if(isActive)Text("Active",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
        }
        Text(s.base,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
         Button(onClick={connectAndLoadModels(s.base,s.key,navigateOnSuccess=true,fromScreen=LanternScreen.SAVED_SERVERS)},enabled=!testing,modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Connect to ${s.name}"}){Text(if(testing&&isActive)"Connecting…" else "Connect")}
         OutlinedButton(onClick={renameTarget=s;renameDraft=s.name},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Rename ${s.name}"}){Text("Rename")}
         OutlinedButton(onClick={val updated=savedServers.filterNot{serverDedupeKey(it.base)==serverDedupeKey(s.base)};savedServers=updated;saveSavedServers(prefs,updated);announce("Deleted ${s.name}")},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Delete ${s.name}"}){Text("Delete")}
        }
       }
      }
     }
    }
    renameTarget?.let{target->
     AlertDialog(
      onDismissRequest={renameTarget=null},
      title={Text("Rename Server")},
      text={OutlinedTextField(renameDraft,{renameDraft=it},label={Text("Server name")},singleLine=true,modifier=Modifier.fillMaxWidth())},
      confirmButton={TextButton(onClick={
       val trimmed=renameDraft.trim()
       val dedupe=serverDedupeKey(target.base)
       val updated=savedServers.map{if(serverDedupeKey(it.base)==dedupe){if(trimmed.isBlank())it.copy(name=defaultServerName(it.base,it.backend),isCustomName=false) else it.copy(name=trimmed,isCustomName=true)} else it}
       savedServers=updated;saveSavedServers(prefs,updated)
       announce("Renamed server to ${updated.firstOrNull{serverDedupeKey(it.base)==dedupe}?.name?:trimmed}")
       renameTarget=null
      }){Text("Save")}},
      dismissButton={TextButton(onClick={renameTarget=null}){Text("Cancel")}}
     )
    }
   }
   LanternScreen.SELECT_MODEL->{
    var searchQuery by remember{mutableStateOf("")}
    var showUndownloaded by remember{mutableStateOf(false)}
    val readyModels=models.filter{it.isDownloaded}
    val undownloadedModels=models.filter{!it.isDownloaded}
    val baseList=if(showUndownloaded)models else readyModels
    val filteredModels=baseList.filter{searchQuery.isBlank()||it.id.contains(searchQuery,ignoreCase=true)}
    Column(Modifier.fillMaxSize().padding(padding).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
     Text("Server: ${activeServerDisplayName()}",style=MaterialTheme.typography.titleSmall)
     OutlinedTextField(searchQuery,{searchQuery=it},modifier=Modifier.fillMaxWidth().semantics{contentDescription="Search models"},label={Text("Search models")},singleLine=true)
     if(models.isEmpty()){
      Text("Server found, but no models are currently loaded.",Modifier.semantics{liveRegion=LiveRegionMode.Polite})
     }else if(readyModels.isEmpty()&&!showUndownloaded){
      Text("No downloaded models are ready on this server.",Modifier.semantics{liveRegion=LiveRegionMode.Polite})
     }
     LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
      items(filteredModels,key={it.id}){m->
       val selected=m.id==model
       val badge=m.availabilityLabel?:if(m.isDownloaded)"Downloaded / Ready" else "Not downloaded"
       Row(
        Modifier.fillMaxWidth().heightIn(min=56.dp).clickable{
         if(!m.isDownloaded){
          announce(m.unavailableMessage?:"This model is not downloaded on the server. Download or load it on your PC first.")
         }else{
          model=m.id;if(activeServerType()=="lm_studio")lmStudioContext=prefs.getString(lmStudioContextKey(base,m.id),"")?:"";saveSettings();announce("Selected model ${m.id}");screen=LanternScreen.CHAT
         }
        }.padding(vertical=6.dp,horizontal=4.dp).semantics{
         contentDescription="${m.id}, $badge${if(m.capabilitySummary.isNotBlank())", ${m.capabilitySummary}" else ""}${if(selected)", Selected" else ""}"
         stateDescription=if(selected)"Selected" else "Not selected"
        },
        verticalAlignment=Alignment.CenterVertically
       ){
        RadioButton(selected=selected,onClick=null)
        Column(Modifier.weight(1f).padding(start=8.dp)){
         Text(m.id,style=MaterialTheme.typography.bodyLarge)
         Text(badge,style=MaterialTheme.typography.labelSmall,color=if(m.isDownloaded)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
         if(m.capabilitySummary.isNotBlank())Text(m.capabilitySummary,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
       }
      }
      if(undownloadedModels.isNotEmpty()){
       item{
        OutlinedButton(
         onClick={
          showUndownloaded=!showUndownloaded
          announce(if(showUndownloaded)"Showing ${undownloadedModels.size} un-downloaded catalog models" else "Hidden ${undownloadedModels.size} un-downloaded catalog models")
         },
         modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).padding(top=8.dp).semantics{contentDescription=if(showUndownloaded)"Hide un-downloaded catalog models" else "Show un-downloaded catalog models (${undownloadedModels.size})"}
        ){
         Text(if(showUndownloaded)"Hide un-downloaded catalog models" else "Show un-downloaded catalog models (${undownloadedModels.size})")
        }
       }
      }
     }
    }
   }
    LanternScreen.SETTINGS->{Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
      SettingsHeading("Accessibility and performance settings")
     SettingsLink("Speech & Accessibility","Auto-read, TTS rate, and speech speed options"){screen=LanternScreen.VOICE_SETTINGS}
     SettingsLink("Assistant & Audio","Hands-free voice, assistant launch, and audio cues"){screen=LanternScreen.ASSISTANT_SETTINGS}
     SettingsLink("Camera Settings","Countdown timer, capture haptics, and volume shutter"){screen=LanternScreen.CAMERA_SETTINGS}
     SettingsLink("Guided Focus & Vision Assistance","Focus cues, haptic lock feedback, and automatic low-light torch"){screen=LanternScreen.FOCUS_ASSIST}
     if(base.isNotBlank()&&activeServerType()=="ollama")SettingsLink("Ollama Model Memory","Context window, keep-alive, and loaded model RAM"){screen=LanternScreen.OLLAMA_SETTINGS}
     if(base.isNotBlank()&&activeServerType()=="lm_studio")SettingsLink("LM Studio Model Settings","Choose a model, set context length, and load it on the server"){screen=LanternScreen.LM_STUDIO_SETTINGS}
     if(base.isNotBlank()&&activeServerType()=="koboldcpp")SettingsLink("KoboldCpp Settings","Server identity, loaded model, version, and API connection details"){screen=LanternScreen.KOBOLDCPP_SETTINGS}
     SettingsLink("RAM Saver & Performance","Image size, saved history, context, and photo cache"){screen=LanternScreen.RAM_SAVER}
     SettingsLink("TTS Engine & Voice","Choose an installed speech engine, then open the separate voice picker"){ttsReturnScreen=LanternScreen.SETTINGS;screen=LanternScreen.TTS}
     SettingsLink("System Prompts","Create, select, edit, import, and export prompts"){screen=LanternScreen.PROMPTS}
     SettingsLink("Backup & Restore","Export and restore Lantern settings as JSON"){screen=LanternScreen.BACKUP}
     Text("Lantern v${BuildConfig.VERSION_NAME}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(top=12.dp).semantics{contentDescription="Lantern version ${BuildConfig.VERSION_NAME}"})
    }}
    LanternScreen.VOICE_SETTINGS->{Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
     SettingsHeading("Speech & Accessibility")
     SettingSwitch("Auto-read replies","Speak each completed reply automatically",autoRead,{autoRead=it;saveSettings();if(!it)a.stopSpeak()})
     SettingSwitch("Stream sentences to TTS while generating","Speak completed sentences live as the model streams",streamTts,{streamTts=it;saveSettings()})
     SettingSwitch("Hide <think> reasoning from speech","Strip <think>...</think> blocks from Auto-Read and Listen playback",stripThinkFromTts,{stripThinkFromTts=it;saveSettings()})
     Text("TTS speech rate · ${"%.2f".format(speechRate)}×")
     Slider(speechRate,{speechRate=it;a.speechRate(it);saveSettings()},valueRange=.75f..2.5f,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).semantics{contentDescription="Speech rate, 0.75 to 2.5 times"})
     SettingSwitch("Speak speed stats with TTS","Include the estimated speed line when reading",speakSpeed,{speakSpeed=it;saveSettings()})
     SettingsLink("TTS Engine & Voice","Choose an installed speech engine, then open the separate voice picker"){ttsReturnScreen=LanternScreen.VOICE_SETTINGS;screen=LanternScreen.TTS}
    }}
    LanternScreen.ASSISTANT_SETTINGS->{Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
     SettingsHeading("Assistant & Audio")
     SettingSwitch("Hands-free conversation loop","Listen again one second after Lantern finishes speaking",handsfreeLoop,{handsfreeLoop=it;saveSettings();if(!it)a.stopSpeak()})
     SettingSwitch("Quick chat mode","Automatically send recognized voice input",quickChat,{quickChat=it;saveSettings()})
     SettingSwitch("Volume Down starts voice while speaking","Stop speech and open voice input with Volume Down",volumeDownVoice,{volumeDownVoice=it;saveSettings()})
     SettingSwitch("Auto-start voice input","Start listening when Lantern opens as the digital assistant",autoStart,{autoStart=it;saveSettings()})
     SettingSwitch("Play subtle audio cues","Cue voice input readiness, audio recording, photo capture, and generation",audioCues,{audioCues=it;saveSettings()})
    }}
    LanternScreen.KOBOLDCPP_SETTINGS->KoboldCppSettingsScreen(
     padding=padding,
     serverUrl=base,
     model=model,
     version=koboldVersion,
     diagnostics=koboldDiagnostics,
     diagnosticsBusy=koboldDiagnosticsBusy,
     onCheckDiagnostics={
      if(!koboldDiagnosticsBusy){
       koboldDiagnosticsBusy=true
       koboldDiagnostics="Checking KoboldCpp server capabilities…"
       a.lifecycleScope.launch(Dispatchers.IO){
        val result=runCatching{fetchKoboldCppDiagnostics(base,key)}
        withContext(Dispatchers.Main){
         koboldDiagnosticsBusy=false
         koboldDiagnostics=result.getOrElse{"Diagnostics unavailable: "+it.message}
         a.announce(koboldDiagnostics)
        }
       }
      }
     },
     onRefresh={connectAndLoadModels(base,key,false,screen,activeApiProtocol(),activeServerType())}
    )
    LanternScreen.LM_STUDIO_SETTINGS->LmStudioSettingsScreen(
     padding=padding,
     models=models,
     selectedModel=model,
     contextLength=lmStudioContext,
     status=lmStudioStatus,
     busy=lmStudioBusy,
     onModelSelected={selected->model=selected;lmStudioContext=prefs.getString(lmStudioContextKey(base,selected),"")?:"";saveSettings()},
     onContextLengthChange={lmStudioContext=it;saveActiveLmStudioSettings()},
     onLoad={
      if(!lmStudioBusy){
       lmStudioBusy=true;lmStudioStatus="Loading model on LM Studio…"
       a.lifecycleScope.launch(Dispatchers.IO){
        val result=runCatching{loadLmStudioModel(base,key,model,lmStudioContext)}
        withContext(Dispatchers.Main){
         lmStudioBusy=false
         result.onSuccess{message->lmStudioStatus=message;saveActiveLmStudioSettings();announce(message);connectAndLoadModels(base,key,false,screen,activeApiProtocol(),activeServerType())}
          .onFailure{error->lmStudioStatus="Load failed: ${error.message}";Log.e("LanternNetwork","LM Studio model load failed: ${error.message}",error);announce(lmStudioStatus)}
        }
       }
      }
     },
     onRefresh={connectAndLoadModels(base,key,false,screen,activeApiProtocol(),activeServerType())}
    )
    LanternScreen.OLLAMA_SETTINGS->OllamaSettingsScreen(
     padding=padding,
     contextWindow=ollamaContext,
     keepAlive=ollamaKeepAlive,
     ramInfo=ramInfo,
     ramBusy=ramBusy,
     onContextWindowChange={ollamaContext=it;saveSettings();saveActiveOllamaSettings()},
     onKeepAliveChange={ollamaKeepAlive=it;saveSettings();saveActiveOllamaSettings()},
     onCheckRam={
      if(!ramBusy){
       ramBusy=true
       ramInfo="Checking loaded model…"
       a.lifecycleScope.launch(Dispatchers.IO){
        val result=runCatching{checkOllamaRam(base,activeApiProtocol())}
        withContext(Dispatchers.Main){
         ramBusy=false
         ramInfo=result.getOrElse{"RAM info unavailable: "+it.message}
         announce(ramInfo)
        }
       }
      }
     }
    )
    LanternScreen.RAM_SAVER->{Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
     SettingsHeading("RAM Saver & performance")
     Text("Photo processing. Smaller values reduce image memory and upload size, but can remove fine detail.")
     Text("Maximum photo edge")
     RamSaverPolicy.IMAGE_MAX_DIMENSIONS.forEach{edge->RadioButtonRow("$edge pixels",imageMaxDimension==edge){imageMaxDimension=edge;saveSettings()}}
     Text("JPEG quality. Lower values make smaller uploads; 80 is the existing default.")
     RamSaverPolicy.JPEG_QUALITY_OPTIONS.forEach{quality->RadioButtonRow("$quality percent",imageJpegQuality==quality){imageJpegQuality=quality;saveSettings()}}
     Text("Maximum photos in one message")
     RamSaverPolicy.MAX_IMAGES_OPTIONS.forEach{count->RadioButtonRow("$count ${if(count==1)"photo" else "photos"}",maxImagesPerTurn==count){maxImagesPerTurn=count;saveSettings()}}
     SettingSwitch("Show photo previews","Turn off to avoid decoding and retaining preview bitmaps in the chat. Photos can still be sent to the model.",showImagePreviews,{showImagePreviews=it;saveSettings()})
     SettingsHeading("Conversation memory")
     Text("Limit the number of recent turns sent with each request. One turn is one user message and its reply. This reduces request size and model context use; it does not delete chat history.")
     RamSaverPolicy.CONTEXT_TURN_OPTIONS.forEach{count->RadioButtonRow(if(count==0)"All turns" else "$count recent turns",contextTurnLimit==count){contextTurnLimit=count;saveSettings()}}
     SettingSwitch("Omit images from saved history","Keep a [Photo attached] placeholder in the legacy history mirror to reduce preferences storage. SQLite keeps the original attachments.",omitImages,{omitImages=it;saveSettings()})
     SettingSwitch("Show generation speed","Display estimated tokens per second",showSpeed,{showSpeed=it;saveSettings()})
     SettingSwitch("Show Read Text camera button","Add an OCR-focused camera action to chat",showOcr,{showOcr=it;saveSettings()})
     SettingSwitch("Keep screen awake during responses","Keep the display on while chat is visible. Android Doze can still suspend background network access; this does not guarantee a connection after the screen is off.",keepAwake,{keepAwake=it;saveSettings()})
     Button(onClick={a.clearPhotoCache();announce("Temporary photo cache cleared")},enabled=imageBatchCount==0,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Clear temporary photo cache"}){Text("Clear Temporary Photo Cache")}
    }}
   LanternScreen.CAMERA_SETTINGS->{Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){SettingsHeading("Capture Countdown Timer");Text("A countdown before a camera capture. Each remaining second is announced and signaled with a subtle tick.");listOf(0 to "Off",3 to "3 seconds",5 to "5 seconds",10 to "10 seconds").forEach{(value,label)->RadioButtonRow(label,cameraCountdown==value){cameraCountdown=value;saveSettings()}};SettingSwitch("Vibrate on photo capture and attachment","Use a short haptic pulse when a photo is taken or attached",cameraHaptics,{cameraHaptics=it;saveSettings()});SettingSwitch("Volume button shutter","Use Volume Up or Volume Down to capture while the camera is open",volumeShutter,{volumeShutter=it;saveSettings()});SettingSwitch("Single-image mode for OpenAI servers","Send only one photo per turn to OpenAI-compatible servers that limit images",singleImageOpenAi,{singleImageOpenAi=it;saveSettings()})}}
   LanternScreen.FOCUS_ASSIST->{Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){Text("Tap an area in the camera preview to focus there. Lantern also uses the camera focus state and image analysis to guide capture.");SettingSwitch("Guided Focus Cues","Announce when focus is searching or locked",focusCues,{focusCues=it;saveSettings()});SettingSwitch("Focus Lock Haptic","Use a gentle vibration when camera focus locks",focusHaptic,{focusHaptic=it;saveSettings()});SettingSwitch("Focus Lock Speech","Speak brief focus status updates",focusSpeech,{focusSpeech=it;saveSettings()});SettingSwitch("Auto Torch in Low Light","Turn on the camera flashlight when the preview is dark",autoTorch,{autoTorch=it;saveSettings()})}}
     LanternScreen.TTS->{
      key(ttsRefresh){
      val enginePackage=prefs.getString("tts_engine","")?:""
      val engineLabel=a.availableTtsEngines.firstOrNull{it.first==enginePackage}?.second
       ?:if(enginePackage.isBlank())"System Default" else "Selected engine is not currently listed"
      val selectedVoiceId=prefs.getString("tts_voice",null)?:a.currentTtsVoiceName
      val selectedVoice=a.availableTtsVoices.firstOrNull{it.name==selectedVoiceId}
      Column(
       Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
       verticalArrangement=Arrangement.spacedBy(10.dp)
      ){
       Text(
        if(a.ttsInitializationError)"Speech has been paused after an engine error."
        else if(a.isTtsReady)"Text-to-speech is ready."
        else "Loading installed speech engines…",
        Modifier.semantics{liveRegion=LiveRegionMode.Polite}
       )
       if(a.ttsInitializationError){
        Text("Lantern has paused speech rather than continuing through a possible Android system-default fallback. Restart the selected engine to try again.")
       }
       Text("Android may fall back to its system-default engine if the selected provider stops responding.")
       SettingsHeading("Speech engine")
       Text("Selected engine: $engineLabel")
       if(enginePackage.isNotBlank())Text("Engine package: $enginePackage")
       RadioButtonRow("System Default",enginePackage.isBlank()){
        a.selectTtsEngine("")
        ttsRefresh++
       }
       a.availableTtsEngines.forEach{(name,label)->
        RadioButtonRow(label,enginePackage==name){
         a.selectTtsEngine(name)
         ttsRefresh++
        }
       }
       SettingsHeading("Voice selection")
       Text(
        selectedVoice?.let{"Current voice: ${it.label}. Provider language: ${it.localeDisplayName} (${it.localeTag})."}
         ?:if(selectedVoiceId.isNullOrBlank())"The selected engine will choose its default voice."
         else "Saved voice identifier: $selectedVoiceId"
       )
       OutlinedButton(
        onClick={screen=LanternScreen.TTS_VOICE},
        enabled=a.availableTtsVoices.isNotEmpty(),
        modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{
         contentDescription="Choose a voice from ${a.availableTtsVoices.size} voices reported by the selected speech engine"
        }
       ){Text("Choose Voice")}
       Button(
        onClick={a.speak("Lantern speech preview. This is the voice currently selected in Lantern.")},
        modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Test selected text-to-speech voice"}
       ){Text("Test Voice")}
       OutlinedButton(
        onClick={a.restartSelectedTtsEngine()},
        modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Restart the selected speech engine without changing its selection"}
       ){Text("Restart Selected Speech Engine")}
      }
      }
     }
     LanternScreen.TTS_VOICE->{
      key(ttsRefresh){
      var voiceQuery by remember{mutableStateOf("")}
      val tokens=voiceQuery.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter{it.isNotBlank()}
      val selectedVoiceId=prefs.getString("tts_voice",null)?:a.currentTtsVoiceName
      val selectedVoice=a.availableTtsVoices.firstOrNull{it.name==selectedVoiceId}
      val selectedEnginePackage=prefs.getString("tts_engine","")?:""
      val selectedEngineLabel=a.availableTtsEngines.firstOrNull{it.first==selectedEnginePackage}?.second
       ?:if(selectedEnginePackage.isBlank())"System Default" else "Selected engine is not currently listed"
      val filteredVoices=if(tokens.isEmpty())a.availableTtsVoices else a.availableTtsVoices.filter{voice->
       val hay=voice.searchText.lowercase(Locale.ROOT)
       tokens.all{hay.contains(it)}
      }
      LaunchedEffect(voiceQuery,filteredVoices.size){
       if(voiceQuery.isNotBlank()){
        // Avoid interrupting TalkBack on every keystroke; announce the settled result count.
        delay(450)
        announce("${filteredVoices.size} ${if(filteredVoices.size==1)"voice" else "voices"} found")
       }
      }
      Column(
       Modifier.fillMaxSize().padding(padding).padding(16.dp),
       verticalArrangement=Arrangement.spacedBy(8.dp)
      ){
       Text(
        if(a.isTtsReady)"Text-to-speech is ready." else "Loading voices…",
        Modifier.semantics{liveRegion=LiveRegionMode.Polite}
       )
       Text("Voice provider: $selectedEngineLabel")
       if(selectedEnginePackage.isNotBlank())Text("Provider package: $selectedEnginePackage")
       Text("The language and region shown below come from the provider's metadata. They do not necessarily identify the accent of an imported or cloned recording.")
       OutlinedTextField(
        voiceQuery,{voiceQuery=it},
        modifier=Modifier.fillMaxWidth().semantics{contentDescription="Search voices by name, language, provider ID or feature"},
        label={Text("Search voices")},
        placeholder={Text("e.g. English UK, English US, custom voice")},
        singleLine=true
       )
       LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
        item{
         RadioButtonRow(
          "Engine default voice",
          prefs.getString("tts_voice",null).isNullOrBlank()
         ){
          prefs.edit().remove("tts_voice").apply()
          a.selectTtsVoice("")
          ttsRefresh++
         }
        }
        items(filteredVoices,key={it.name}){voice->
         Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
          RadioButtonRow(
           voice.label,
           prefs.getString("tts_voice",null)==voice.name,
           description="${voice.label}. Language ${voice.localeDisplayName}, ${voice.localeTag}. Quality ${voice.qualityLabel}. Latency ${voice.latencyLabel}. ${if(voice.networkRequired)"Network required" else "No network required"}.",
          ){
           a.selectTtsVoice(voice.name)
           ttsRefresh++
          }
          Text(
           "${voice.localeDisplayName} (${voice.localeTag}) · ${voice.qualityLabel} quality · ${voice.latencyLabel} latency" +
            if(voice.networkRequired)" · Network required" else " · No network reported",
           Modifier.fillMaxWidth().padding(start=52.dp,end=8.dp,bottom=6.dp),
           style=MaterialTheme.typography.bodySmall,
           color=MaterialTheme.colorScheme.onSurfaceVariant
          )
         }
        }
       }
       selectedVoice?.let{voice->
        SettingsHeading("Selected voice details")
        Text("Provider-reported language: ${voice.localeDisplayName} (${voice.localeTag})")
        if("pocket-tts" in voice.features && voice.localeTag=="en-US"){
         Text("Pocket TTS currently reports its English model as English (United States). Imported or cloned voice recordings do not carry a separate locale in the provider metadata, so this label describes the model's locale rather than confirming the speaker's accent.")
        }
        Text("Voice quality: ${voice.qualityLabel}")
        Text("Voice latency: ${voice.latencyLabel}")
        Text(if(voice.networkRequired)"Requires a network connection." else "Provider reports no network connection requirement.")
        val publicFeatures=voice.features.filterNot{it.startsWith("pocket-tts-display-name:")};if(publicFeatures.isNotEmpty())Text("Provider features: ${publicFeatures.joinToString(", ")}")
        Text("Provider voice identifier (not a file name): ${voice.name}")
       }
       Button(
        onClick={a.speak("Lantern speech preview. This is the voice currently selected in Lantern.")},
        modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Test selected text-to-speech voice"}
       ){Text("Test Voice")}
      }
      }
     }
   LanternScreen.PROMPTS->{Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){SettingSwitch("Append /no_think to prompts","Disable chain-of-thought reasoning on supported Qwen models",noThinkMode,{noThinkMode=it;saveSettings()});SettingsHeading("Select a prompt");prompts.forEach{preset->RadioButtonRow(preset.title,selectedPrompt==preset.id){selectedPrompt=preset.id;editingPromptId=preset.id;promptTitle=preset.title;promptDraft=preset.text;promptImported=preset.isImported;systemPrompt=preset.text;prefs.edit().putString("system_prompt",systemPrompt).putString("selected_prompt",selectedPrompt).apply()}};Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Button(onClick={editingPromptId=null;promptTitle="";promptDraft="";promptImported=false},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Create a new system prompt"}){Text("New Prompt")};OutlinedButton(onClick={a.importPrompt.launch(arrayOf("text/plain"))},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Import prompt from text file"}){Text("Import Prompt")}};if(promptImported){Text("Imported prompt (read-only)",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary);OutlinedButton(onClick={val baseTitle=promptTitle.ifBlank{"Imported prompt"};promptTitle="$baseTitle (Copy)";editingPromptId=null;promptImported=false;announce("Editable copy created")},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).semantics{contentDescription="Make editable copy of imported prompt"}){Text("Make Editable Copy")}};OutlinedTextField(promptTitle,{if(!promptImported)promptTitle=it},readOnly=promptImported,modifier=Modifier.fillMaxWidth(),label={Text("Prompt name")},singleLine=true);OutlinedTextField(promptDraft,{if(!promptImported)promptDraft=it},readOnly=promptImported,modifier=Modifier.fillMaxWidth().semantics{if(promptImported)stateDescription="Imported prompt, read-only"},label={Text("System prompt")},minLines=6);if(!promptImported){Button(onClick={if(promptTitle.isBlank()||promptDraft.isBlank())announce("Enter a prompt name and prompt text")else{val next=prompts.toMutableList();val index=editingPromptId?.let{id->next.indexOfFirst{it.id==id}}?:-1;val entry=PromptPreset(editingPromptId?:UUID.randomUUID().toString(),promptTitle.trim(),promptDraft,false);if(index>=0)next[index]=entry else next.add(entry);prompts=next;editingPromptId=entry.id;savePromptPresets(prefs,next);systemPrompt=entry.text;selectedPrompt=entry.id;saveSettings();announce("Prompt saved and selected")}},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Save and select this prompt"}){Text("Save Prompt")}};Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedButton(onClick={if(editingPromptId==null)announce("Select a prompt to delete")else if(prompts.size<=1)announce("Keep at least one prompt preset")else{val deleteId=editingPromptId!!;val next=prompts.filterNot{it.id==deleteId};if(next.size==prompts.size)announce("Select a prompt to delete")else{prompts=next;if(selectedPrompt==deleteId){val replacement=next.first();selectedPrompt=replacement.id;systemPrompt=replacement.text;promptTitle=replacement.title;promptDraft=replacement.text;promptImported=replacement.isImported;editingPromptId=replacement.id;saveSettings()}else{editingPromptId=selectedPrompt;next.firstOrNull{it.id==selectedPrompt}?.let{promptTitle=it.title;promptDraft=it.text;promptImported=it.isImported}};savePromptPresets(prefs,next);announce("Prompt deleted")}}},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Delete current prompt"}){Text("Delete Prompt")};OutlinedButton(onClick={if(promptDraft.isBlank())announce("Select or enter a prompt first")else{a.transferText=promptDraft;a.exportPrompt.launch((promptTitle.ifBlank{"lantern-prompt"}.replace(Regex("[^A-Za-z0-9_-]"),"_"))+".txt")}},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Export prompt as text file"}){Text("Export Prompt")}}}}
   LanternScreen.BACKUP->{Column(Modifier.fillMaxSize().padding(padding).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){Text("Export server, speech, camera, accessibility, prompt presets, RAM Saver, and assistant preferences to a portable JSON file. API keys and server credentials are deliberately excluded. Existing keys on this device are retained for matching saved-server addresses when importing.");SettingSwitch("Include Chat History (text only)","Include saved conversations as text; image and audio payloads are omitted",includeChatHistoryBackup,{includeChatHistoryBackup=it;a.includeHistoryInBackup=it});Button(onClick={a.includeHistoryInBackup=includeChatHistoryBackup;a.exportBackup.launch("lantern-settings.json")},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Export credential-free Lantern settings as JSON"}){Text("Export Settings (No Credentials)")};OutlinedButton(onClick={a.importBackup.launch(arrayOf("application/json","text/json"))},enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Import credential-free settings from JSON; server keys are not imported"}){Text("Import / Restore Settings")}}}
 }
}
if(permissionIssue!=null)AlertDialog(onDismissRequest={permissionIssue=null;a.clearVoiceInputSettingsRequired()},title={Text(if(a.ttsInitializationError)"Speech engine needs attention" else "Permission or service needed")},text={Text(permissionIssue!!)},confirmButton={when{a.voiceInputSettingsRequired->TextButton(onClick={permissionIssue=null;a.openVoiceInputSettings()}){Text("Open Voice Input Settings")};a.ttsInitializationError->TextButton(onClick={permissionIssue=null;a.clearVoiceInputSettingsRequired();screen=LanternScreen.TTS}){Text("Open Speech Settings")};else->TextButton(onClick={permissionIssue=null;a.openAppSettings()}){Text("Open App Settings")}}},dismissButton={TextButton(onClick={permissionIssue=null;a.clearVoiceInputSettingsRequired()}){Text("Close")}})
}

@Composable private fun KoboldCppSettingsScreen(
 padding:PaddingValues,
 serverUrl:String,
 model:String,
 version:String,
 diagnostics:String,
 diagnosticsBusy:Boolean,
 onCheckDiagnostics:()->Unit,
 onRefresh:()->Unit
){
 Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
  SettingsHeading("KoboldCpp connection settings")
  Text("Server address: $serverUrl")
  Text("KoboldCpp version: ${version.ifBlank{"Not reported"}}")
  Text("Loaded model: ${model.ifBlank{"No model reported"}}")
  Text("Chat transport: OpenAI-compatible /v1/chat/completions")
  Text("KoboldCpp also provides a native KoboldAI API for sampler controls, token counting and generation management. Lantern keeps those controls separate from the OpenAI-compatible chat connection.")
  Button(onClick=onCheckDiagnostics,enabled=!diagnosticsBusy,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text(if(diagnosticsBusy)"Checking…" else "Check capabilities and server load")}
  if(diagnostics.isNotBlank())Text(diagnostics,Modifier.semantics{liveRegion=LiveRegionMode.Polite})
  OutlinedButton(onClick=onRefresh,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text("Refresh server details")}
 }
}

@Composable private fun LmStudioSettingsScreen(
 padding:PaddingValues,
 models:List<ModelOption>,
 selectedModel:String,
 contextLength:String,
 status:String,
 busy:Boolean,
 onModelSelected:(String)->Unit,
 onContextLengthChange:(String)->Unit,
 onLoad:()->Unit,
 onRefresh:()->Unit
){
 Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
  SettingsHeading("LM Studio model settings")
  Text("Choose an installed language model")
  if(models.isEmpty())Text("No LM Studio language models were returned by the native API.")
  models.forEach{item->
   Row(Modifier.fillMaxWidth().heightIn(min=52.dp).clickable{onModelSelected(item.id)}.semantics{contentDescription="${item.displayName?:item.id}, ${item.id}, ${item.availabilityLabel?:if(item.isDownloaded)"Loaded and ready" else "Installed, not loaded"}";stateDescription=if(item.id==selectedModel)"Selected" else "Not selected"},verticalAlignment=Alignment.CenterVertically){
    RadioButton(selected=item.id==selectedModel,onClick={onModelSelected(item.id)})
    Column(Modifier.weight(1f).padding(start=8.dp)){
     Text(item.displayName?:item.id)
     if(item.displayName!=null&&item.displayName!=item.id)Text(item.id,style=MaterialTheme.typography.bodySmall)
     Text(item.availabilityLabel?:if(item.isDownloaded)"Loaded / Ready" else "Installed, not loaded",style=MaterialTheme.typography.labelSmall)
    }
   }
  }
  if(models.any{it.supportsModelManagement}){
   OutlinedTextField(
    value=contextLength,
    onValueChange={value->if(value.all{it.isDigit()})onContextLengthChange(value)},
    label={Text("Context length in tokens")},
    placeholder={Text("Blank = automatic")},
    singleLine=true,
    modifier=Modifier.fillMaxWidth().semantics{contentDescription="Context length in tokens. Leave blank for automatic."}
   )
   Text("Loading a model here uses LM Studio's native model-management API. It may take time and use substantial memory.")
   Button(onClick=onLoad,enabled=!busy&&selectedModel.isNotBlank()&&models.any{it.id==selectedModel&&it.supportsModelManagement},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text(if(busy)"Loading model…" else "Load selected model")}
  }else{
   Text("This LM Studio server exposes the older v0 model-list API. Model loading and context controls are managed in LM Studio on your computer. Load a model there, then refresh Lantern.")
  }
  OutlinedButton(onClick=onRefresh,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){Text("Refresh model list")}
  if(status.isNotBlank())Text(status,Modifier.semantics{liveRegion=LiveRegionMode.Polite})
 }
}

@Composable private fun OllamaSettingsScreen(
 padding:PaddingValues,
 contextWindow:String,
 keepAlive:String,
 ramInfo:String,
 ramBusy:Boolean,
 onContextWindowChange:(String)->Unit,
 onKeepAliveChange:(String)->Unit,
 onCheckRam:()->Unit
){
 Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
  SettingsHeading("Ollama model memory")
  Text("Context window")
  listOf("Auto","8192","16384","32768","65536").forEach{value->RadioButtonRow(value,contextWindow==value){onContextWindowChange(value)}}
  Text("Keep model loaded")
  listOf("5m","30m","2h","Always").forEach{value->RadioButtonRow(value,keepAlive==value){onKeepAliveChange(value)}}
  Button(onClick=onCheckRam,enabled=!ramBusy,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).semantics{contentDescription="Check loaded Ollama model RAM and VRAM usage"}){Text(if(ramBusy)"Checking…" else "Check Loaded Model RAM")}
  if(ramInfo.isNotBlank())Text(ramInfo,Modifier.semantics{liveRegion=LiveRegionMode.Polite})
 }
}

@Composable private fun SettingsHeading(text:String){Text(text,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=12.dp).semantics{heading()})}
@Composable private fun SettingsLink(title:String,description:String,onClick:()->Unit){OutlinedButton(onClick=onClick,modifier=Modifier.fillMaxWidth().heightIn(min=64.dp).semantics{contentDescription="$title. $description"}){Column(Modifier.fillMaxWidth()){Text(title,style=MaterialTheme.typography.titleMedium);Text(description,style=MaterialTheme.typography.bodySmall)}}}
@Composable private fun SettingSwitch(title:String,description:String,checked:Boolean,onChecked:(Boolean)->Unit){
 Row(
  Modifier.fillMaxWidth().heightIn(min=64.dp).padding(vertical=6.dp)
   .toggleable(value=checked,onValueChange=onChecked,role=Role.Switch)
   .semantics(mergeDescendants=true){stateDescription=if(checked)"On" else "Off"},
  verticalAlignment=Alignment.CenterVertically
 ){
  Column(Modifier.weight(1f)){
   Text(title,style=MaterialTheme.typography.bodyLarge)
   Text(description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  }
  // The row is the single actionable switch node. The visual Switch has no
  // independent click action, preventing a duplicate focus stop.
  Switch(checked,onCheckedChange=null,modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp))
 }
}
@Composable private fun RadioButtonRow(label:String,selected:Boolean,description:String=label,onClick:()->Unit){
 Row(
  Modifier.fillMaxWidth().heightIn(min=52.dp)
   .selectable(selected=selected,onClick=onClick,role=Role.RadioButton)
   .semantics(mergeDescendants=true){contentDescription=description},
  verticalAlignment=Alignment.CenterVertically
 ){
  // The row owns the single radio-button action. A second clickable node on
  // the Material radio itself would create duplicate TalkBack focus stops.
  RadioButton(selected=selected,onClick=null)
  Text(label)
 }
}
private fun decodePhotoPreview(bytes:ByteArray):Bitmap?{
 val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
 BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
 if(bounds.outWidth<=0||bounds.outHeight<=0)return null
 var sample=1
 while(maxOf(bounds.outWidth,bounds.outHeight)/sample>RamSaverPolicy.PREVIEW_MAX_DIMENSION)sample*=2
 return BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.RGB_565})
}
private fun decodeBase64PhotoPreview(photo:String):Bitmap? = runCatching{decodePhotoPreview(Base64.decode(photo,Base64.DEFAULT))}.getOrNull()

@Composable private fun InlineImagePreview(photo:String,description:String,modifier:Modifier){
 val bitmap by produceState<Bitmap?>(initialValue=null,photo){
  value=withContext(Dispatchers.IO){decodeBase64PhotoPreview(photo)}
 }
 bitmap?.let{Image(it.asImageBitmap(),description,modifier)}
}

@Composable private fun StoredImagePreview(reference:StoredAttachmentReference,index:Int,a:MainActivity,modifier:Modifier){
 val bitmap by produceState<Bitmap?>(initialValue=null,reference){
  value=withContext(Dispatchers.IO){runCatching{decodePhotoPreview(a.readAttachmentBytes(reference))}.getOrNull()}
 }
 bitmap?.let{Image(it.asImageBitmap(),"Attached photo $index",modifier)}
}
@Composable private fun ChatScreenContent(turns:List<Turn>,input:String,onInput:(String)->Unit,images:List<String>,imageBatchCount:Int,onImages:(List<String>)->Unit,attachedAudio:String?,attachedAudioSecs:Int,onRemoveAudio:()->Unit,recordingAudio:Boolean,voiceInputActive:Boolean,connectionBanner:String,onReconnectNow:()->Unit,reconnectRequiresUserAction:Boolean,busy:Boolean,status:String,liveSpeed:String,showSpeed:Boolean,showOcr:Boolean,showImagePreviews:Boolean,speakStatsEnabled:Boolean,stripThinkFromTts:Boolean,quickChat:Boolean,error:String?,speaking:Boolean,serverName:String,selectedModel:String,onChangeModel:()->Unit,a:MainActivity,onSend:()->Unit,onRegenerate:(Int)->Unit,onModify:(Int,String)->Unit,padding:PaddingValues){
 val ctx=LocalContext.current;var attachMenu by remember{mutableStateOf(false)};var modifyIndex by remember{mutableIntStateOf(-1)};var sendAfterVoiceStop by remember{mutableStateOf(false)}
 fun submitComposer(){if(voiceInputActive){sendAfterVoiceStop=true;a.stopVoiceInput()}else onSend()}
 val modelLabel=selectedModel.ifBlank{"No model selected"}
 Scaffold(modifier=Modifier.padding(top=padding.calculateTopPadding()),topBar={
  Column(Modifier.fillMaxWidth()){
   Surface(tonalElevation=2.dp,modifier=Modifier.fillMaxWidth().clickable(onClick=onChangeModel).semantics(mergeDescendants=true){contentDescription="Connected to $serverName. Model $modelLabel. Change model"}){
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
     Column(Modifier.weight(1f)){
      Text(serverName,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
      Text("Model: $modelLabel",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
     }
     Text("Change Model",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
    }
   }
   if(connectionBanner.isNotBlank()){
    Surface(color=MaterialTheme.colorScheme.errorContainer,modifier=Modifier.fillMaxWidth()){
     Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
      Text(connectionBanner,color=MaterialTheme.colorScheme.onErrorContainer,style=MaterialTheme.typography.labelLarge,modifier=Modifier.weight(1f).semantics{liveRegion=LiveRegionMode.Polite})
      TextButton(onClick=onReconnectNow,enabled=!busy,modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription=when{busy->"Saving the interrupted reply; reconnect will start automatically";reconnectRequiresUserAction->"Open Server Setup to review the server URL or API key";else->"Reconnect now"}}){
       Text(when{busy->"Saving…";reconnectRequiresUserAction->"Review Server Setup";else->"Reconnect Now"},color=MaterialTheme.colorScheme.onErrorContainer)
      }
     }
    }
   }
  }
 },bottomBar={Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal=10.dp,vertical=6.dp)){if(imageBatchCount>0)Text("Preparing $imageBatchCount photos…",Modifier.fillMaxWidth().semantics{contentDescription="Preparing $imageBatchCount photos";liveRegion=LiveRegionMode.Polite}.padding(8.dp));if(recordingAudio)Button(onClick={a.stopWavRecording()},colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).padding(bottom=6.dp).semantics{contentDescription="Stop audio recording"}){Text("Stop Recording")};if(attachedAudio!=null)Row(Modifier.fillMaxWidth().padding(bottom=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){Text("Audio clip (${attachedAudioSecs}s WAV)",Modifier.semantics{contentDescription="Audio clip attached, $attachedAudioSecs seconds"},style=MaterialTheme.typography.bodyMedium);TextButton(onClick=onRemoveAudio,modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Remove attached audio clip"}){Text("Remove audio")}};if(images.isNotEmpty())Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){Text("${images.size} attached",Modifier.semantics{contentDescription="${images.size} photos attached"});if(showImagePreviews)images.forEachIndexed{index,photo->InlineImagePreview(photo,"Attached photo ${index+1}",Modifier.size(64.dp).padding(4.dp).clip(RoundedCornerShape(8.dp)))};TextButton(onClick={onImages(emptyList());a.quickPrompt=null},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Remove all attached photos"}){Text("Remove all")}};ChatComposerControls(
 input = input,
 onInputChange = { a.cancelHandsFreePending(); if(speaking) a.stopSpeak(); onInput(it) },
 voiceInputActive = voiceInputActive,
 onVoiceButtonClick = { if(voiceInputActive){a.stopVoiceInput()}else{a.cancelHandsFreePending();if(speaking)a.stopSpeak();val originalDraft=input;a.requestVoice(onPartial={partial->onInput(VoiceTranscriptDraft.append(originalDraft,partial))}){heard->val updated=VoiceTranscriptDraft.append(originalDraft,heard);onInput(updated);if(sendAfterVoiceStop){sendAfterVoiceStop=false;a.lifecycleScope.launch{delay(100);onSend()}}else if(quickChat){a.lifecycleScope.launch{delay(100);onSend()}}}} },
 onSubmitClick = { submitComposer() },
 busy = busy,
 recordingAudio = recordingAudio,
 imageBatchCount = imageBatchCount,
 leadingActions = {
Box{IconButton(onClick={attachMenu=true},enabled=imageBatchCount==0,modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Add attachment"}){Icon(Icons.Default.Add,"Add attachment")};DropdownMenu(attachMenu,{attachMenu=false}){DropdownMenuItem(text={Text("Take Photo")},onClick={attachMenu=false;a.requestCamera(quick=false,maxPhotos=a.maxPhotosPerTurn()-images.size)});DropdownMenuItem(text={Text("Choose from Gallery")},onClick={attachMenu=false;a.launchGallery((a.maxPhotosPerTurn()-images.size).coerceAtLeast(0))});DropdownMenuItem(text={Text("Attach Text or Markdown")},onClick={attachMenu=false;a.textFile.launch(arrayOf("text/plain","text/markdown","text/x-markdown","application/octet-stream"))});DropdownMenuItem(text={Text(if(recordingAudio)"Stop Recording" else "Record Audio")},onClick={attachMenu=false;a.requestAudioRecording()})}};IconButton(onClick={a.requestCamera("Describe what is shown in this image clearly and concisely, including any visible text, labels, or important details.",true)},enabled=imageBatchCount==0,modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Describe photo"}){Icon(Icons.Default.CameraAlt,"Describe photo")};if(showOcr)IconButton(onClick={a.requestCamera("Read all visible text in this image verbatim, in logical reading order, without extra commentary.",true)},enabled=imageBatchCount==0,modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).semantics{contentDescription="Read Text OCR: capture visible text"}){Icon(Icons.Default.TextFields,"Read Text")}
 }
);}},content={contentPadding->LazyColumn(Modifier.fillMaxSize().padding(contentPadding).padding(horizontal=14.dp),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(vertical=14.dp)){if(turns.isEmpty())item{Text("Chat with a local model through Lantern.",Modifier.padding(16.dp))};if(busy)item{Column(Modifier.fillMaxWidth().padding(8.dp)){Text(status,Modifier.semantics{liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.titleMedium);if(showSpeed&&liveSpeed.isNotBlank())Text(liveSpeed)}};if(error!=null)item{Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.errorContainer)){Text(error,Modifier.padding(16.dp).semantics{liveRegion=LiveRegionMode.Polite},color=MaterialTheme.colorScheme.onErrorContainer)}};itemsIndexed(turns){index,turn->Column(Modifier.fillMaxWidth()){Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=RoundedCornerShape(20.dp),modifier=Modifier.align(Alignment.End).widthIn(max=340.dp)){Column(Modifier.padding(14.dp)){
 Text("You said",style=MaterialTheme.typography.labelMedium,modifier=Modifier.semantics{heading()})
 if(showImagePreviews){turn.images.ifEmpty{turn.image?.let(::listOf).orEmpty()}.forEachIndexed{photoIndex,photo->InlineImagePreview(photo,"Attached photo ${photoIndex+1}",Modifier.sizeIn(maxWidth=220.dp,maxHeight=180.dp).clip(RoundedCornerShape(12.dp)))};turn.imageReferences.forEachIndexed{photoIndex,reference->StoredImagePreview(reference,turn.images.size+photoIndex+1,a,Modifier.sizeIn(maxWidth=220.dp,maxHeight=180.dp).clip(RoundedCornerShape(12.dp)))}}else if(turn.images.isNotEmpty()||turn.image!=null||turn.imageReferences.isNotEmpty()){Text("Photo attached")};Text(turn.user)}};Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp)){
 Text("Lantern response",style=MaterialTheme.typography.labelMedium,modifier=Modifier.semantics{heading()})
 val parsed=parseThink(turn.answer);var thinkExpanded by remember(index,turn.answer.length){mutableStateOf(false)};if(parsed.thinkText.isNotBlank()){TextButton(onClick={thinkExpanded=!thinkExpanded},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription=if(thinkExpanded)"Hide thinking process" else "Show thinking process";stateDescription=if(thinkExpanded)"Expanded" else "Collapsed"}){Text(if(thinkExpanded)"Hide thinking" else "Show thinking")};if(thinkExpanded){Text(parsed.thinkText,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(bottom=8.dp))}};Text(
 parsed.visibleText.ifBlank{if(busy&&index==turns.lastIndex)status else ""},
 Modifier.semantics{
  // Keep the actual response text in the native Compose semantics tree.
  // A long contentDescription would replace the Text node's natural text
  // semantics and make selection/braille navigation less predictable.
  if(parsed.visibleText.isBlank()&&busy&&index==turns.lastIndex)contentDescription=status
 }
);if(turn.answer.isNotBlank()&&showSpeed&&(!busy||index!=turns.lastIndex))Text("${turn.tokenCount} estimated tokens • ${"%.1f".format(turn.speedTps)} t/s",Modifier.semantics{contentDescription="Approximately ${turn.tokenCount} tokens at ${"%.1f".format(turn.speedTps)} tokens per second"},style=MaterialTheme.typography.labelSmall);if(turn.answer.isNotBlank()&&(!busy||index!=turns.lastIndex))Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){TextButton(onClick={if(speaking)a.stopSpeak()else a.speak(spokenReply(turn,speakStatsEnabled,stripThinkFromTts))},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription=if(speaking)"Stop speaking" else "Listen to reply"}){Icon(if(speaking)Icons.Default.Stop else Icons.Default.VolumeUp,null);Text(if(speaking)"Stop" else "Listen")};TextButton(onClick={val cm=ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager;cm.setPrimaryClip(ClipData.newPlainText("Lantern response",turn.answer));a.announce("Response copied")},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Copy response"}){Icon(Icons.Default.ContentCopy,null);Text("Copy")};TextButton(onClick={runCatching{ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,turn.answer),"Share Lantern response"))}.onFailure{a.announce("Unable to share response")}},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Share response"}){Icon(Icons.Default.Share,null);Text("Share")};TextButton(onClick={onRegenerate(index)},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Regenerate response"}){Icon(Icons.Default.Refresh,null);Text("Regenerate")};Box{TextButton(onClick={modifyIndex=index},modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="Modify response length"}){Text("Length")};DropdownMenu(expanded=modifyIndex==index,onDismissRequest={modifyIndex=-1}){DropdownMenuItem(text={Text("Shorter")},onClick={modifyIndex=-1;onModify(index,"Rewrite your previous answer more concisely while preserving the important details.")});DropdownMenuItem(text={Text("Longer")},onClick={modifyIndex=-1;onModify(index,"Rewrite your previous answer with more detail and explanation.")})}}}}}}}}})
}

private fun historyArray(value:Any?):JSONArray=when(value){is JSONArray->value;is JSONObject->value.optJSONArray("turns")?:JSONArray();else->JSONArray()}
private fun turnList(arr:JSONArray):List<Turn> =(0 until arr.length()).map{idx->val o=arr.optJSONObject(idx)?:JSONObject();val legacy=o.optString("image").takeIf{!it.isNullOrBlank()&&it!="null"};val list=o.optJSONArray("images")?.let{a->(0 until a.length()).mapNotNull{a.optString(it).takeIf(String::isNotBlank)}}?:legacy?.let(::listOf).orEmpty();Turn(o.optString("user"),o.optString("answer"),list.firstOrNull(),o.optInt("tokens"),o.optDouble("speed"),list)}
private fun loadCurrentTurns(prefs:android.content.SharedPreferences):List<Turn> = runCatching { turnList(JSONArray(prefs.getString("current_chat","[]"))) }.getOrDefault(emptyList())
private fun estimateTokens(text:String)=((text.length+3)/4).coerceAtLeast(1)
private fun spokenReply(turn:Turn,includeStats:Boolean,stripThink:Boolean=true):String{val body=if(stripThink)stripThinkBlocks(turn.answer) else turn.answer;return body+if(includeStats)". ${turn.tokenCount} estimated tokens, ${"%.1f".format(turn.speedTps)} tokens per second." else ""}
internal fun createLanternChatHttpClient():OkHttpClient =
 OkHttpClient.Builder()
  .connectTimeout(30,TimeUnit.SECONDS)
  // A model may spend several minutes reasoning before its first token.
  // The separate health watchdog distinguishes slow generation from outages.
  .readTimeout(10,TimeUnit.MINUTES)
  .callTimeout(0,TimeUnit.SECONDS)
  // Chat requests are user-authored POSTs. Never transparently replay them
  // after a socket failure; save the partial reply and let the user decide.
  .retryOnConnectionFailure(false)
  .followRedirects(false)
  .followSslRedirects(false)
  .build()

private val chatClient=createLanternChatHttpClient()
private fun isDefaultNetworkAvailable(context:Context):Boolean{
 val cm=context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
 return cm.activeNetwork!=null
}

private fun isDeviceIdleMode(context:Context):Boolean{
 val power=context.getSystemService(Context.POWER_SERVICE) as? PowerManager
 return power?.isDeviceIdleMode==true
}
private fun isHttpEndpointResponding(base:String,path:String,key:String):Boolean{
 var connection:HttpURLConnection?=null
 return try{
  ServerUrlValidator.requireSafeConnectionTransport(base)
  connection=URL(base.trimEnd('/')+path).openConnection() as HttpURLConnection
  connection.instanceFollowRedirects=false
  connection.connectTimeout=3000
  connection.readTimeout=3000
  if(key.isNotBlank()){
   ServerUrlValidator.requireSafeBearerTransport(base,key)
   connection.setRequestProperty("Authorization","Bearer $key")
  }
  EndpointReachabilityPolicy.hasHttpResponse(connection.responseCode)
 }catch(error:Exception){
  if(ReconnectPolicy.outcomeForFailure(error)==ReconnectAttemptOutcome.WAIT_FOR_USER)throw error
  false
 }finally{
  runCatching{connection?.disconnect()}
 }
}

private suspend fun checkServerLiveness(base:String,key:String,apiProtocol:String,serverType:String=""):Boolean=withContext(Dispatchers.IO){
 if(base.isBlank())return@withContext false
 if(!ServerUrlValidator.isSafeConnectionTransport(base))return@withContext false
 // LM Studio v0-only installations remain valid connections; use the same
 // v1-then-v0 model-list fallback as initial discovery.
 if(serverType=="lm_studio"){
  return@withContext (
   isHttpEndpointResponding(base,"/api/v1/models",key)||
    isHttpEndpointResponding(base,"/api/v0/models",key)
  )
 }
 val path=EndpointReachabilityPolicy.livenessPath(serverType,apiProtocol)
 var c:HttpURLConnection?=null
 try{
  c=URL(base.trimEnd('/')+path).openConnection() as HttpURLConnection;c?.instanceFollowRedirects=false
  c.connectTimeout=3000;c.readTimeout=3000
  if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);c.setRequestProperty("Authorization","Bearer $key")}
  val code=c.responseCode
  // llama.cpp uses 503 while the model is still loading. That is a reachable
  // server, although it is not ready to accept inference yet.
  // Authentication responses prove that the endpoint is back even
  // though the saved credential may need attention. Let the model-list fetch
  // report the actionable 401/403 error instead of treating it as no network.
  // Any HTTP response proves that the configured endpoint itself is
  // reachable. Model-loading, auth, rate-limit and provider errors are not
  // network loss; fetchModels/chat will surface their actual status.
  val reachable=EndpointReachabilityPolicy.hasHttpResponse(code)
  Log.d("LanternNetwork","liveness type=${serverType.ifBlank{"unknown"}} endpoint=$path http=$code reachable=$reachable")
  reachable
 }catch(e:Exception){
  Log.w("LanternNetwork","liveness failed type=${serverType.ifBlank{"unknown"}} endpoint=$path: ${e.message}")
  if(ReconnectPolicy.outcomeForFailure(e)==ReconnectAttemptOutcome.WAIT_FOR_USER)throw e
  false
 }finally{
  runCatching{c?.disconnect()}
 }
}
private data class ActiveLanIpv4Range(
 val localAddress:String,
 val prefixLength:Int,
 val interfaceName:String,
 val range:LanIpv4HostRange
)

private fun activeLanIpv4Range(context:Context):ActiveLanIpv4Range?{
 val appContext=context.applicationContext
 val connectivity=appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
 val networks=(listOfNotNull(connectivity.activeNetwork)+connectivity.allNetworks.toList()).distinct()
 fun hasTransport(network:Network,transport:Int)=
  connectivity.getNetworkCapabilities(network)?.hasTransport(transport)==true
 val selectedNetwork=networks.firstOrNull{hasTransport(it,NetworkCapabilities.TRANSPORT_WIFI)}
  ?:networks.firstOrNull{hasTransport(it,NetworkCapabilities.TRANSPORT_ETHERNET)}
  ?:return null
 val properties=connectivity.getLinkProperties(selectedNetwork)?:return null
 val ipv4=properties.linkAddresses.firstOrNull{it.address is Inet4Address}?:return null
 val localAddress=ipv4.address.hostAddress?:return null
 val range=LanIpv4Subnet.hosts(localAddress,ipv4.prefixLength)?:return null
 return ActiveLanIpv4Range(localAddress,ipv4.prefixLength,properties.interfaceName.orEmpty(),range)
}

private suspend fun discoverSinglePort(context:Context,port:Int,checkLmStudio:Boolean=true):List<Server> = withContext(Dispatchers.IO){
 val activeRange=activeLanIpv4Range(context)?:return@withContext emptyList()
 val semaphore=Semaphore(16)
 activeRange.range.hosts.map{host->
  async{
   semaphore.withPermit{
    probe("http://$host:$port",checkLmStudio=checkLmStudio||port==1234,quickProbe=true,preferredPort=port)
   }
  }
 }.awaitAll().filterNotNull().distinctBy{serverDedupeKey(it.base)}
}

private suspend fun discover(
 context:Context,
 onProgress:suspend(completed:Int,total:Int,percent:Int)->Unit={_,_,_->}
):List<Server> = withContext(Dispatchers.IO){
 val appContext=context.applicationContext
 val connectivity=appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
 val activeNetwork=connectivity.activeNetwork
 val capabilities=activeNetwork?.let(connectivity::getNetworkCapabilities)
 val wifi=appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
 val activeRange=activeLanIpv4Range(appContext)
 val transports=capabilities?.let{caps->buildList{
  if(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))add("wifi")
  if(caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))add("cellular")
  if(caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))add("ethernet")
  if(caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))add("vpn")
 }.joinToString(",")}?: "none"
 Log.i(
  "LanternDiscovery",
  "network snapshot wifiEnabled=${wifi.isWifiEnabled} activeTransports=${transports} selectedInterface=${activeRange?.interfaceName?:"none"} localIpv4=${activeRange?.localAddress?:"unavailable"} prefixLength=${activeRange?.prefixLength?:-1} linkProperties=${activeNetwork?.let{connectivity.getLinkProperties(it)?.linkAddresses?.joinToString(",")}?:"none"}"
 )
 val mdnsCandidates=try{
  withContext(Dispatchers.Main){LanMdnsDiscovery.discoverLmStudio(context)}
 }catch(cancelled:CancellationException){
  throw cancelled
 }catch(error:Exception){
  Log.e("LanternDiscovery","mDNS discovery call failed: ${error.message}",error)
  emptyList()
 }
 Log.i("LanternDiscovery","mDNS candidate count=${mdnsCandidates.size}")
 val mdnsServers=mdnsCandidates.mapNotNull{url->
  val candidatePort=runCatching{URI(url).port}.getOrNull()
  probe(url,checkLmStudio=true,quickProbe=false,preferredPort=candidatePort)
 }
 Log.i("LanternDiscovery","mDNS compatible server count=${mdnsServers.size}")
 if(activeRange==null){
  Log.w("LanternDiscovery","subnet scan skipped: active Wi-Fi/Ethernet IPv4 LinkProperties unavailable; mDNS compatible servers=${mdnsServers.size}")
  return@withContext mdnsServers.distinctBy{serverDedupeKey(it.base)}
 }
 val hosts=activeRange.range.hosts
 if(hosts.isEmpty()){
  Log.i("LanternDiscovery","subnet scan skipped: prefix /${activeRange.prefixLength} has no other IPv4 hosts to probe")
  return@withContext mdnsServers.distinctBy{serverDedupeKey(it.base)}
 }
 val semaphore=Semaphore(48)
 val ports=listOf(11434,5272,5001,8080,8000,5000,1234)
 val totalTargets=hosts.size*ports.size
 Log.i(
  "LanternDiscovery",
  "subnet scan started interface=${activeRange.interfaceName} local=${activeRange.localAddress}/${activeRange.prefixLength} hosts=${hosts.size} availableHosts=${activeRange.range.availableHostCount} truncated=${activeRange.range.truncated} ports=${ports.joinToString(",")} targets=$totalTargets concurrency=48"
 )
 val completed=java.util.concurrent.atomic.AtomicInteger(0)
 val lastProgressBucket=java.util.concurrent.atomic.AtomicInteger(0)
 val scanned=hosts.flatMap{host->
  ports.map{port->
   async{
    semaphore.withPermit{
     val server=probe("http://$host:$port",checkLmStudio=true,quickProbe=true,preferredPort=port)
     val done=completed.incrementAndGet()
     val bucket=((done.toLong()*5L)/totalTargets.toLong()).toInt().coerceAtMost(5)
     var shouldReport=false
     while(true){
      val previous=lastProgressBucket.get()
      if(bucket<=previous)break
      if(lastProgressBucket.compareAndSet(previous,bucket)){
       shouldReport=true
       break
      }
     }
     if(shouldReport)onProgress(done,totalTargets,bucket*20)
     server
    }
   }
  }
 }.awaitAll().filterNotNull()
 val unique=(mdnsServers+scanned).distinctBy{serverDedupeKey(it.base)}
 Log.i(
  "LanternDiscovery",
  "subnet scan completed targets=$totalTargets completed=${completed.get()} compatibleResponses=${scanned.size} uniqueCompatibleServers=${unique.size} truncated=${activeRange.range.truncated}"
 )
 unique
}
private fun formatLanternKbHealth(health:LanternKbHealth):String=buildList{
 add(if(health.cacheReady)"RAG cache ready" else "RAG cache degraded")
 health.embeddingProvider?.let{add("embedding provider $it")}
 health.configuredEmbeddingModel?.let{add("embedding model $it")}
 health.embeddingStorageIdentity?.let{add("storage identity $it")}
 health.cacheGeneration?.let{add("cache generation $it")}
}.joinToString(", ")

private suspend fun probe(
 base:String,
 key:String="",
 checkLmStudio:Boolean=true,
 quickProbe:Boolean=false,
 preferredPort:Int?=null
):Server?=withContext(Dispatchers.IO){
 val norm=normalizeServerUrl(base)
 if(norm.isBlank()||!ServerUrlValidator.isSafeConnectionTransport(norm))return@withContext null
 val port=preferredPort?:runCatching{URI(norm).port}.getOrNull()
 val standardDiscoveryPorts=setOf(11434,5272,5001,8080,8000,5000,1234)
 val allowFullFallback=!quickProbe&&(port==null||port !in standardDiscoveryPorts)

 fun ollamaServer(native:Pair<List<ModelOption>,Boolean>)=
  Server("Ollama API",norm,native.first,"ollama",native.second,"ollama")
 fun koboldServer(version:String,models:Pair<List<ModelOption>,Boolean>)=
  Server("KoboldCpp",norm,models.first,"openai",models.second,"koboldcpp",version)
 fun lmStudioServer(models:List<ModelOption>)=
  Server("LM Studio",norm,models,"openai",true,"lm_studio")

 // Known product ports are probed with their most likely API first. The slower
 // multi-API fingerprint fallback is reserved for mDNS/custom ports.
 if(port==11434){
  val native=readModelEndpoint(norm,"/api/tags","models",key,quickProbe)
  if(native!=null){
   Log.i("LanternNetwork","probe success type=ollama endpoint=/api/tags models=${native.first.size}")
   return@withContext ollamaServer(native)
  }
 }
 if(port==5001){
  val version=readKoboldCppVersion(norm,key,quickProbe)
  if(version!=null){
   val models=readModelEndpoint(norm,"/v1/models","data",key,quickProbe)
   if(models!=null){
    Log.i("LanternNetwork","probe success type=koboldcpp endpoint=/api/extra/version version=$version models=${models.first.size}")
    return@withContext koboldServer(version,models)
   }
  }
 }
 if(port==1234&&checkLmStudio){
  val models=readLmStudioModels(norm,key,quickProbe)
  if(models!=null){
   Log.i("LanternNetwork","probe success type=lm_studio endpoint=/api/v1/models-or-v0/models models=${models.size}")
   return@withContext lmStudioServer(models)
  }
 }

 if(allowFullFallback){
  val version=readKoboldCppVersion(norm,key,quickProbe)
  if(version!=null){
   val models=readModelEndpoint(norm,"/v1/models","data",key,quickProbe)
   if(models!=null)return@withContext koboldServer(version,models)
  }
  val native=readModelEndpoint(norm,"/api/tags","models",key,quickProbe)
  if(native!=null)return@withContext ollamaServer(native)
 }

 val openAi=readModelEndpoint(norm,"/v1/models","data",key,quickProbe)
 if(openAi==null){
  if(allowFullFallback&&checkLmStudio){
   val models=readLmStudioModels(norm,key,quickProbe)
   if(models!=null)return@withContext lmStudioServer(models)
  }
  return@withContext null
 }

 // The KoboldCpp fingerprint is now only requested after /v1/models has
 // answered, rather than against every closed or unrelated address/port.
 if(port!=5001&&allowFullFallback){
  val version=readKoboldCppVersion(norm,key,quickProbe)
  if(version!=null)return@withContext koboldServer(version,openAi)
 }
 if(checkLmStudio&&port!=1234&&allowFullFallback){
  val models=readLmStudioModels(norm,key,quickProbe)
  if(models!=null)return@withContext lmStudioServer(models)
 }
 val lanternKbHealth=readLanternKbHealth(norm,key,quickProbe)
 if(lanternKbHealth!=null){
  Log.i("LanternNetwork","probe success type=lantern_kb cacheReadiness=${lanternKbHealth.readiness} cacheReady=${lanternKbHealth.cacheReady} models=${openAi.first.size}")
  return@withContext Server("LanternKB",norm,openAi.first,"openai",openAi.second,"lantern_kb",serverDetails=formatLanternKbHealth(lanternKbHealth))
 }
 val isLlamaCpp=openAi.first.any{it.capabilitySummary.isNotBlank()}
 val openAiType=if(isLlamaCpp)"llama_cpp" else "openai_compatible"
 val openAiName=if(isLlamaCpp)"llama.cpp" else "OpenAI-compatible API"
 Log.i("LanternNetwork","probe success type=$openAiType endpoint=/v1/models models=${openAi.first.size}")
 Server(openAiName,norm,openAi.first,"openai",openAi.second,openAiType)
}
private fun throwIfProviderFailure(
 connection: HttpURLConnection,
 key: String,
 quickProbe: Boolean
) {
 if(quickProbe)return
 val code=connection.responseCode
 val shouldSurface=code==401||code==403||
  code==408||code==425||code==429||code in 500..599
 if(!shouldSurface)return
 val body=runCatching {
  connection.errorStream?.let{readBoundedUtf8(it,8*1024)}.orEmpty()
 }.getOrNull().orEmpty()
 throw providerHttpFailure(code,body,key)
}

private fun readKoboldCppVersion(base:String,key:String="",quickProbe:Boolean=false):String?{
 var c:HttpURLConnection?=null
 return try{
  c=URL(base.trimEnd('/')+"/api/extra/version").openConnection() as HttpURLConnection;c?.instanceFollowRedirects=false
  c.connectTimeout=if(quickProbe)1000 else 2500;c.readTimeout=if(quickProbe)1500 else 4000
  if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);c.setRequestProperty("Authorization","Bearer $key")}
  val code=c.responseCode
  throwIfProviderFailure(c,key,quickProbe)
  if(code !in 200..299)return null
  val payload=JSONObject(readBoundedUtf8(c.inputStream,131072))
  if(payload.optString("result")!="KoboldCpp")return null
  payload.optString("version").takeIf{it.isNotBlank()}
 }catch(e:Exception){
  if(e is ProviderHttpException&&!quickProbe)throw e
  if(!quickProbe)Log.d("LanternNetwork","KoboldCpp fingerprint unavailable: ${e.message}")
  null
 }finally{runCatching{c?.disconnect()}}
}
private fun readLmStudioModels(base:String,key:String="",quickProbe:Boolean=false):List<ModelOption>?{
 val endpoints=listOf("/api/v1/models","/api/v0/models")
 endpoints.forEach{path->
  var c:HttpURLConnection?=null
  try{
   c=URL(base.trimEnd('/')+path).openConnection() as HttpURLConnection;c?.instanceFollowRedirects=false
   c.connectTimeout=if(quickProbe)1000 else 2500;c.readTimeout=if(quickProbe)1500 else 4000
   if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);c.setRequestProperty("Authorization","Bearer $key")}
   val code=c.responseCode
   throwIfProviderFailure(c,key,quickProbe)
   if(code !in 200..299){
    if(!quickProbe)Log.d("LanternNetwork","LM Studio model discovery endpoint=$path HTTP $code")
    return@forEach
   }
   val payload=JSONObject(readBoundedUtf8(c.inputStream,4194304))
   val descriptors=ServerMetadataParser.parseLmStudioModels(payload) ?: return@forEach
   return descriptors.map{item->
    ModelOption(
     id=item.id,
     isDownloaded=item.loaded,
     availabilityLabel=if(item.loaded)"Loaded / Ready" else "Installed, not loaded",
     unavailableMessage=if(item.loaded)null else "This model is installed in LM Studio but is not loaded. Load it in LM Studio on your PC, then refresh Lantern's model list.",
     displayName=item.displayName,
     capabilitySummary=item.capabilitySummary,
     supportsModelManagement=item.supportsModelManagement
    )
   }
  }catch(e:Exception){
   if(e is ProviderHttpException&&!quickProbe)throw e
   if(!quickProbe)Log.d("LanternNetwork","LM Studio model discovery failed endpoint=$path: ${e.message}")
  }finally{
   runCatching{c?.disconnect()}
  }
 }
 return null
}
private fun readLanternKbHealth(base:String,key:String,quickProbe:Boolean=false):LanternKbHealth?{
 var c:HttpURLConnection?=null
 return try{
  c=URL(base.trimEnd('/')+"/health").openConnection() as HttpURLConnection;c?.instanceFollowRedirects=false
  c.connectTimeout=if(quickProbe)1000 else 2500
  c.readTimeout=if(quickProbe)1500 else 4000
  if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);c.setRequestProperty("Authorization","Bearer $key")}
  val code=c.responseCode
  throwIfProviderFailure(c,key,quickProbe)
  if(code !in 200..299)return null
  ServerMetadataParser.parseLanternKbHealth(JSONObject(readBoundedUtf8(c.inputStream,131072)))
 }catch(e:Exception){
  if(e is ProviderHttpException&&!quickProbe)throw e
  Log.d("LanternNetwork","LanternKB fingerprint unavailable: ${e.message}")
  null
 }finally{runCatching{c?.disconnect()}}
}
private fun readModelEndpoint(base:String,path:String,arrayKey:String,key:String="",quickProbe:Boolean=false):Pair<List<ModelOption>,Boolean>?{
 var c:HttpURLConnection?=null
 return try{
  c=URL(base.trimEnd('/')+path).openConnection() as HttpURLConnection;c?.instanceFollowRedirects=false
  c.connectTimeout=if(quickProbe)1000 else 2500;c.readTimeout=if(quickProbe)1500 else 4000
  if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);c.setRequestProperty("Authorization","Bearer $key")}
  val code=c.responseCode
  throwIfProviderFailure(c,key,quickProbe)
  if(code !in 200..299)return null
  val json=JSONObject(readBoundedUtf8(c.inputStream,4194304))
  val catalogue=ServerMetadataParser.parseOpenAiModelCatalog(json,arrayKey)?:return null
  val models=catalogue.models.map{item->ModelOption(item.id,item.loaded,capabilitySummary=item.capabilitySummary)}
  models to catalogue.hasAvailabilityMetadata
 }catch(error:Exception){
  if(error is ProviderHttpException&&!quickProbe)throw error
  null
 }finally{runCatching{c?.disconnect()}}
}
private fun fetchLoadedModelIds(base:String,key:String):Pair<Boolean,Set<String>>{
 val endpoint=base.trimEnd('/')+"/openai/loadedmodels"
 val c=URL(endpoint).openConnection() as HttpURLConnection;c.instanceFollowRedirects=false
 return try{
  c.connectTimeout=2000;c.readTimeout=2000
  if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);c.setRequestProperty("Authorization","Bearer $key")}
  if(c.responseCode !in 200..299) return false to emptySet()
  val payload=readBoundedUtf8(c.inputStream,524288).trim()
  val ids=mutableSetOf<String>()
  if(payload.startsWith("[")){
   val arr=JSONArray(payload)
   for(i in 0 until arr.length()){
    val item=arr.opt(i)
    when(item){
     is String->if(item.isNotBlank())ids.add(item)
     is JSONObject->(item.optString("id").takeIf{it.isNotBlank()}?:item.optString("name").takeIf{it.isNotBlank()})?.let{ids.add(it)}
    }
   }
  }else if(payload.startsWith("{")){
   val obj=JSONObject(payload)
   val arr=obj.optJSONArray("data")?:obj.optJSONArray("models")?:JSONArray()
   for(i in 0 until arr.length()){
    val item=arr.opt(i)
    when(item){
     is String->if(item.isNotBlank())ids.add(item)
     is JSONObject->(item.optString("id").takeIf{it.isNotBlank()}?:item.optString("name").takeIf{it.isNotBlank()})?.let{ids.add(it)}
    }
   }
  }
  true to ids
 }catch(_:Exception){
  false to emptySet()
 }finally{
  c.disconnect()
 }
}
private fun fetchOllamaRuntimeInfo(base:String,key:String):Pair<String,List<String>>{
 fun get(path:String):JSONObject?{
  var c:HttpURLConnection?=null
  return try{
   c=URL(base.trimEnd('/')+path).openConnection() as HttpURLConnection;c?.instanceFollowRedirects=false
   c.connectTimeout=1800;c.readTimeout=1800
   if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);c.setRequestProperty("Authorization","Bearer $key")}
   if(c.responseCode !in 200..299)return null
   JSONObject(readBoundedUtf8(c.inputStream,262144))
  }catch(_:Exception){null}finally{runCatching{c?.disconnect()}}
 }
 val version=get("/api/version")?.optString("version").orEmpty()
 val models=get("/api/ps")?.optJSONArray("models")
 val running=if(models==null)emptyList()else (0 until models.length()).mapNotNull{i->models.optJSONObject(i)?.let{o->o.optString("name").ifBlank{o.optString("model")}.takeIf{it.isNotBlank()}}}
 return version to running
}
private suspend fun fetchModels(base:String,key:String,knownProtocol:String="",knownServerType:String=""):FetchedModels = withContext(Dispatchers.IO){
 ServerUrlValidator.requireSafeConnectionTransport(base)
 val known=knownProtocol.takeIf{it=="ollama"||it=="openai"}
 val discovered=when{
  known==null->probe(base,key)
  known=="openai"&&(knownServerType.isBlank()||knownServerType=="openai_compatible"||knownServerType=="lm_studio"||knownServerType=="koboldcpp")->{
   val koboldVersion=readKoboldCppVersion(base,key)
   val koboldModels=if(koboldVersion!=null)readModelEndpoint(base,"/v1/models","data",key)else null
   if(koboldVersion!=null&&koboldModels!=null)Server("KoboldCpp",normalizeServerUrl(base),koboldModels.first,"openai",koboldModels.second,"koboldcpp",koboldVersion)
   else{
    val lmModels=readLmStudioModels(base,key)
    if(lmModels!=null)Server("LM Studio",normalizeServerUrl(base),lmModels,"openai",true,"lm_studio")else null
   }
  }
  else->null
 }
 val protocol=known?:discovered?.apiProtocol?:throw IllegalStateException("Server did not expose a supported Ollama, LM Studio, or OpenAI-compatible API.")
 val serverType=discovered?.serverType?.takeIf{it in setOf("lm_studio","koboldcpp","lantern_kb","llama_cpp")}?:knownServerType.ifBlank{discovered?.serverType?:if(protocol=="ollama")"ollama" else "openai_compatible"}
 if(serverType=="lm_studio"){
  val lmModels=discovered?.takeIf{it.serverType=="lm_studio"}?.models
   ?:readLmStudioModels(base,key)
   ?:throw IllegalStateException("LM Studio was identified, but neither its native /api/v1/models nor /api/v0/models endpoint could be read.")
  Log.i("LanternNetwork","models loaded type=lm_studio count=${lmModels.size} ready=${lmModels.count{it.isDownloaded}}")
  return@withContext FetchedModels(lmModels,"openai",serverType="lm_studio")
 }
 val endpoint=base.trimEnd('/')+if(protocol=="ollama")"/api/tags" else "/v1/models"
 val c=if(discovered!=null)null else URL(endpoint).openConnection() as HttpURLConnection
 c?.instanceFollowRedirects=false
 try{
  val payload=if(discovered!=null)"" else {
   val connection=c!!
   connection.connectTimeout=5000;connection.readTimeout=5000
   if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);connection.setRequestProperty("Authorization","Bearer $key")}
   val code=connection.responseCode
   val body=(if(code in 200..299)connection.inputStream else connection.errorStream)?.let{readBoundedUtf8(it,4*1024*1024)}.orEmpty()
   if(code !in 200..299)throw providerHttpFailure(code,body,key)
   body
  }
  val j=if(discovered==null)JSONObject(payload) else JSONObject()
  val arr=if(discovered!=null)JSONArray() else j.optJSONArray(if(protocol=="ollama")"models" else "data")?:JSONArray()
  if(protocol=="ollama"){
   val found=discovered?.models?: (0 until arr.length()).mapNotNull{i->arr.optJSONObject(i)?.let{o->(o.optString("name").takeIf{it.isNotBlank()}?:o.optString("id").takeIf{it.isNotBlank()})?.let{ModelOption(it,true)}}}
   val runtime=fetchOllamaRuntimeInfo(base,key)
   return@withContext FetchedModels(found,protocol,runtime.first,runtime.second,serverType)
  }
  if(discovered!=null&&discovered.models.isEmpty())return@withContext FetchedModels(emptyList(),protocol,serverType=serverType)
  if(arr.length()==0&&discovered==null)return@withContext FetchedModels(emptyList(),protocol,serverType=serverType)
  val (hasLoadedEndpoint,loadedIds)=if(protocol=="openai"&&serverType !in setOf("koboldcpp","lantern_kb","llama_cpp"))fetchLoadedModelIds(base,key) else false to emptySet()
  val objects=(0 until arr.length()).mapNotNull{arr.optJSONObject(it)}
  val hasExplicitCacheMetadata=objects.any{o->o.has("cached")||o.has("loaded")||o.has("downloaded")||o.has("is_loaded")||o.has("is_downloaded")}
  val fetched=if(discovered!=null)discovered.models.map{item->item.copy(isDownloaded=if(hasLoadedEndpoint)item.id in loadedIds||item.isDownloaded else if(discovered.hasCacheMetadata)item.isDownloaded else true)} else objects.mapNotNull{o->
   val id=o.optString("id").takeIf{it.isNotBlank()}?:o.optString("name").takeIf{it.isNotBlank()}?:return@mapNotNull null
   val itemFlag=o.optBoolean("cached",false)||o.optBoolean("loaded",false)||o.optBoolean("downloaded",false)||o.optBoolean("is_loaded",false)||o.optBoolean("is_downloaded",false)
   val isDownloaded=if(hasLoadedEndpoint)(id in loadedIds||itemFlag) else if(hasExplicitCacheMetadata)itemFlag else true
   ModelOption(id,isDownloaded)
  }
  val serverDetails=discovered?.serverDetails.orEmpty().ifBlank{
   if(serverType=="lantern_kb")readLanternKbHealth(base,key)?.let(::formatLanternKbHealth).orEmpty()else ""
  }
  FetchedModels(fetched,protocol,serverVersion=discovered?.serverVersion?:if(serverType=="koboldcpp")readKoboldCppVersion(base,key).orEmpty()else "",serverType=serverType,serverDetails=serverDetails)
 }finally{c?.disconnect()}
}
private fun readBoundedUtf8(input:InputStream,maxBytes:Int):String{
 require(maxBytes>0){"Response size limit must be positive"}
 return input.use{stream->
  val output=ByteArrayOutputStream(minOf(maxBytes,8192))
  val buffer=ByteArray(8192)
  var total=0
  while(true){
   val request=minOf(buffer.size,maxBytes-total+1)
   val count=stream.read(buffer,0,request)
   if(count<0)break
   total+=count
   if(total>maxBytes)throw IOException("Provider response exceeded the $maxBytes-byte limit")
   output.write(buffer,0,count)
  }
  output.toByteArray().toString(Charsets.UTF_8)
 }
}

private fun providerHttpFailure(statusCode:Int,body:String,key:String=""):ProviderHttpException{
 val detail=serverMessage(body)
  .replace('\n',' ')
  .replace('\r',' ')
  .let{message->if(key.isBlank())message else message.replace(key,"[redacted]")}
  .take(512)
 return if(statusCode==401||statusCode==403){
  ProviderAuthenticationException(statusCode,detail)
 }else{
  ProviderHttpException(statusCode,detail)
 }
}

private fun serverMessage(body:String):String=runCatching{val j=JSONObject(body);j.optJSONObject("error")?.optString("message")?.takeIf{it.isNotBlank()}?:j.optString("error").takeIf{it.isNotBlank()}?:body}.getOrDefault(body).ifBlank{"No error message returned by server."}
private suspend fun fetchKoboldCppDiagnostics(base:String,key:String):String=withContext(Dispatchers.IO){
 ServerUrlValidator.requireSafeConnectionTransport(base)
 fun get(path:String):String?{
  var connection:HttpURLConnection?=null
  return try{
   connection=URL(base.trimEnd('/')+path).openConnection() as HttpURLConnection;connection?.instanceFollowRedirects=false
   connection.connectTimeout=3000;connection.readTimeout=4000
   if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);connection.setRequestProperty("Authorization","Bearer $key")}
   if(connection.responseCode !in 200..299)return null
   readBoundedUtf8(connection.inputStream,262144)
  }catch(error:Exception){
   Log.d("LanternNetwork","KoboldCpp diagnostics endpoint=$path unavailable: ${error.message}")
   null
  }finally{runCatching{connection?.disconnect()}}
 }
 fun json(raw:String?):JSONObject?=raw?.let{runCatching{JSONObject(it)}.getOrNull()}
 fun scalar(raw:String?):JSONObject?{
  if(raw.isNullOrBlank())return null
  json(raw)?.let{return it}
  val value=raw.trim().trim('"').toIntOrNull()?:return null
  return JSONObject().put("value",value)
 }
 val version=json(get("/api/extra/version"))
 val props=json(get("/props"))
 val context=scalar(get("/api/extra/true_max_context_length"))
 val performance=json(get("/api/extra/perf"))
 val details=ServerMetadataParser.parseKoboldCppDiagnostics(version,props,context,performance)
 buildList{
  details.version?.let{add("KoboldCpp $it")}
  if(details.features.isNotEmpty())add("Features: ${details.features.joinToString(", ")}")
  details.contextTokens?.let{add("Allocated context: $it tokens")}
  details.visionInput?.let{add("Vision input: ${if(it)"supported" else "not reported"}")}
  details.audioInput?.let{add("Audio input: ${if(it)"supported" else "not reported"}")}
  details.queueLength?.let{add("Waiting requests: $it")}
  details.lastTokensPerSecond?.let{add("Last generation speed: ${"%.1f".format(Locale.getDefault(),it)} tokens/s")}
 }.joinToString(". ").ifBlank{"KoboldCpp responded, but did not return optional diagnostics."}
}

private suspend fun loadLmStudioModel(base:String,key:String,model:String,contextLength:String):String=withContext(Dispatchers.IO){
 ServerUrlValidator.requireSafeConnectionTransport(base)
 require(model.isNotBlank()){"Select a model first."}
 val context=contextLength.trim().takeIf{it.isNotBlank()}?.toIntOrNull()
 require(contextLength.isBlank()||context!=null&&context>0){"Context length must be a positive whole number, or left blank for automatic."}
 val connection=URL(base.trimEnd('/')+"/api/v1/models/load").openConnection() as HttpURLConnection;connection?.instanceFollowRedirects=false
 try{
  connection.requestMethod="POST"
  connection.connectTimeout=5000;connection.readTimeout=120000
  connection.doOutput=true
  connection.setRequestProperty("Content-Type","application/json")
  if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);connection.setRequestProperty("Authorization","Bearer $key")}
  val body=JSONObject().put("model",model).put("echo_load_config",true)
  if(context!=null)body.put("context_length",context)
  connection.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
  val code=connection.responseCode
  val response=(if(code in 200..299)connection.inputStream else connection.errorStream)?.let{readBoundedUtf8(it,64*1024)}.orEmpty()
  if(code !in 200..299)throw providerHttpFailure(code,response,key)
  val json=JSONObject(response)
  if(json.optString("status")!="loaded")throw IllegalStateException("LM Studio did not confirm that the model loaded.")
  val seconds=json.optDouble("load_time_seconds",-1.0)
  "Model loaded successfully"+if(seconds>=0)" in ${"%.1f".format(Locale.getDefault(),seconds)} seconds." else "."
 }finally{connection.disconnect()}
}
private suspend fun checkOllamaRam(base:String,apiProtocol:String):String=withContext(Dispatchers.IO){
 ServerUrlValidator.requireSafeConnectionTransport(base)
 require(apiProtocol=="ollama"){"This check is available for servers exposing the native Ollama API."}
 val c=URL(base.trimEnd('/')+"/api/ps").openConnection() as HttpURLConnection;c?.instanceFollowRedirects=false
 try {
  c.connectTimeout=5000;c.readTimeout=5000
  val code=c.responseCode
  val payload=(if(code in 200..299)c.inputStream else c.errorStream)?.let{readBoundedUtf8(it,1024*1024)}.orEmpty()
  if(code !in 200..299)throw providerHttpFailure(code,payload)
  val models=JSONObject(payload).optJSONArray("models")?:JSONArray()
  if(models.length()==0) return@withContext "No Ollama models are currently loaded."
  val lines=(0 until models.length()).mapNotNull{i->models.optJSONObject(i)?.let{o->
   val name=o.optString("name",o.optString("model","Unknown model"));val size=o.optLong("size",-1L);val vram=o.optLong("size_vram",-1L);val context=o.optInt("context_length",0)
   val format:(Long)->String={bytes->if(bytes<0)"unknown"else String.format(Locale.getDefault(),"%.2f GiB",bytes/1073741824.0)}
   "$name · total ${format(size)} · VRAM ${format(vram)} · context ${if(context>0)context else "unknown"}"
  }}
  lines.joinToString("\n")
 } finally { c.disconnect() }
}
private suspend fun chat(base:String,model:String,key:String,apiProtocol:String,history:List<Turn>,systemPrompt:String,contextTurnLimit:Int,noThinkMode:Boolean,singleImageOpenAi:Boolean,ollamaContext:String,ollamaKeepAlive:String,resolveAttachment:(StoredAttachmentReference)->String,onConnect:(Call)->Unit,onActivity:()->Unit,onToken:suspend(String)->Unit){
 ServerUrlValidator.requireSafeConnectionTransport(base)
 val context=RamSaverPolicy.context(history,contextTurnLimit);val ollama=apiProtocol=="ollama";val hasAudio=context.any{!it.audio.isNullOrBlank()||it.audioReference!=null};val useNativeOllama=ollama&&!hasAudio;val effectiveSystem=if(noThinkMode&&systemPrompt.isNotBlank())"$systemPrompt\n/no_think" else systemPrompt;val messages=JSONArray().put(JSONObject().put("role","system").put("content",effectiveSystem))
 var totalSentImages=0
  var totalAttachmentBase64Chars=0L
  var totalTextChars=systemPrompt.length.toLong()
  val lastImageTurnIdx=context.indexOfLast{it.images.isNotEmpty()||!it.image.isNullOrBlank()||it.imageReferences.isNotEmpty()}
  context.forEachIndexed{idx,turn->
   val inlineAttached=turn.images.ifEmpty{turn.image?.let(::listOf).orEmpty()}
   val (selectedInline,selectedReferences)=if(!useNativeOllama&&singleImageOpenAi){
    if(idx==lastImageTurnIdx){
     if(turn.imageReferences.isNotEmpty())emptyList<String>() to listOf(turn.imageReferences.last())
     else inlineAttached.takeLast(1) to emptyList()
    }else emptyList<String>() to emptyList()
   }else inlineAttached to turn.imageReferences

   val imageCount=selectedInline.size+selectedReferences.size
   val imageChars=selectedInline.sumOf{it.length.toLong()}+
    selectedReferences.sumOf{ChatPayloadPolicy.encodedBase64Chars(it.byteSize)}
   totalSentImages+=imageCount
   totalAttachmentBase64Chars=Math.addExact(totalAttachmentBase64Chars,imageChars)
   totalTextChars=Math.addExact(totalTextChars,turn.user.length.toLong()+turn.answer.length.toLong())
   ChatPayloadPolicy.requireWithinLimits(totalSentImages,totalAttachmentBase64Chars,totalTextChars)

   // Validate file-backed reference sizes before decoding their contents into
   // Base64 strings. A long history can contain many more files than the
   // composer allows for a single new turn.
   val attached=selectedInline+selectedReferences.map(resolveAttachment)
   if(attached.any{it.isEmpty()})throw IllegalStateException("An attached photo was empty and could not be sent.")
   val userText=if(noThinkMode&&idx==context.lastIndex)"${turn.user}\n/no_think" else turn.user
  if(useNativeOllama){
   val msg=JSONObject().put("role","user").put("content",userText)
   if(attached.isNotEmpty())msg.put("images",JSONArray(attached))
   messages.put(msg)
  }else{
   val msg=JSONObject().put("role","user")
   val audioPayload=when{
     !turn.audio.isNullOrBlank()->{
      totalAttachmentBase64Chars=Math.addExact(totalAttachmentBase64Chars,turn.audio.length.toLong())
      ChatPayloadPolicy.requireWithinLimits(totalSentImages,totalAttachmentBase64Chars,totalTextChars)
      turn.audio
     }
     turn.audioReference!=null->{
      val encodedChars=ChatPayloadPolicy.encodedBase64Chars(turn.audioReference.byteSize)
      totalAttachmentBase64Chars=Math.addExact(totalAttachmentBase64Chars,encodedChars)
      ChatPayloadPolicy.requireWithinLimits(totalSentImages,totalAttachmentBase64Chars,totalTextChars)
      resolveAttachment(turn.audioReference)
     }
     else->null
    }
   if(attached.isNotEmpty()||!audioPayload.isNullOrBlank()){
    val blocks=JSONArray()
    val textContent=userText.ifBlank{if(!audioPayload.isNullOrBlank())"Listen to this audio clip." else ""}
    if(textContent.isNotBlank())blocks.put(JSONObject().put("type","text").put("text",textContent))
    attached.forEach{photo->blocks.put(JSONObject().put("type","image_url").put("image_url",JSONObject().put("url","data:image/jpeg;base64,$photo")))}
    if(!audioPayload.isNullOrBlank()){
     blocks.put(JSONObject().put("type","input_audio").put("input_audio",JSONObject().put("data",audioPayload).put("format","wav")))
    }
    msg.put("content",blocks)
   }else{
    msg.put("content",userText)
   }
   messages.put(msg)
  }
  if(turn.answer.isNotBlank())messages.put(JSONObject().put("role","assistant").put("content",turn.answer))
 }
 Log.i("LanternVisionPayload","backend=${if(useNativeOllama)"ollama" else "openai-compatible"} imageCount=$totalSentImages audioIncluded=$hasAudio")
 val endpoint=base.trimEnd('/')+if(useNativeOllama)"/api/chat" else "/v1/chat/completions";Log.i("LanternNetwork","chat request protocol=${if(useNativeOllama)"ollama" else "openai_compatible"} endpoint=${if(useNativeOllama)"/api/chat" else "/v1/chat/completions"} model=$model historyTurns=${context.size}");val body=JSONObject().put("model",model).put("messages",messages).put("stream",true);if(useNativeOllama){if(ollamaContext!="Auto")body.put("options",JSONObject().put("num_ctx",ollamaContext.toInt()));body.put("keep_alive",when(ollamaKeepAlive){"Always"->-1;else->ollamaKeepAlive})};val payload=body.toString();ChatPayloadPolicy.requireFinalRequestWithinLimit(payload.length.toLong());val payloadBytes=payload.toByteArray(Charsets.UTF_8);ChatPayloadPolicy.requireFinalRequestWithinLimit(payloadBytes.size.toLong());val builder=Request.Builder().url(endpoint).header("Content-Type","application/json");if(key.isNotBlank()){ServerUrlValidator.requireSafeBearerTransport(base,key);builder.header("Authorization","Bearer $key")};val request=builder.post(payloadBytes.toRequestBody("application/json; charset=utf-8".toMediaType())).build();val call=chatClient.newCall(request);onConnect(call)
 call.execute().use{response->Log.i("LanternNetwork","chat response http=${response.code} successful=${response.isSuccessful}");if(!response.isSuccessful){val errBody=response.body?.byteStream()?.let{readBoundedUtf8(it,64*1024)}.orEmpty();val msg=serverMessage(errBody).let{if(key.isBlank())it else it.replace(key,"[redacted]")};if(!useNativeOllama&&totalSentImages>1&&(response.code in listOf(400,413,422)||msg.contains("image",ignoreCase=true)||msg.contains("limit",ignoreCase=true)||msg.contains("max",ignoreCase=true))){throw IllegalStateException("This server rejected having more than one image in a turn. Enable Single-image mode for OpenAI servers in Camera Settings, or attach one photo at a time. ($msg)")};throw providerHttpFailure(response.code,errBody,key)};val source=response.body?.source()?:throw IllegalStateException("Server returned an empty response.");while(true){val line=try{source.readUtf8LineStrict(1024L*1024L)}catch(_:EOFException){break};onActivity();val eventLine=if(useNativeOllama)line else if(line.startsWith("data:"))line.removePrefix("data:").trim()else continue;if(!useNativeOllama&&eventLine=="[DONE]")continue;val event=runCatching{JSONObject(eventLine)}.getOrNull()?:continue;if(event.has("error")){val error=event.opt("error");throw IllegalStateException(serverMessage(if(error is JSONObject)error.toString() else error?.toString().orEmpty()))};val value=if(useNativeOllama)event.optJSONObject("message")?.optString("content")else event.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content");if(!value.isNullOrBlank()&&value!="null")onToken(value)}}
}










