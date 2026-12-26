package com.nitin.jarvis

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import java.io.File
import java.io.RandomAccessFile

data class ModelDownloadState(val id:Long,val status:Int,val downloadedBytes:Long,val totalBytes:Long,val reason:Int=0){
 val progress:Int get()=if(totalBytes>0)((downloadedBytes*100)/totalBytes).toInt().coerceIn(0,100) else 0
}

object ModelDownloadManager{
 const val MODEL_FILE="qwen2.5-1.5b-instruct-q4_k_m.gguf"
 const val MODEL_URL="https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"
 private const val PREFS="sarvesh_model"
 private const val KEY_ID="download_id"
 private const val MIN_BYTES=900L*1024L*1024L

 fun modelFile(context:Context)=File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?:context.filesDir,MODEL_FILE)
 fun existingValidModel(context:Context):File?=modelFile(context).takeIf{it.isFile&&it.length()>=MIN_BYTES&&hasGgufHeader(it)}

 fun startDownload(context:Context):Long{
  val file=modelFile(context);file.parentFile?.mkdirs();if(file.exists())file.delete()
  val request=DownloadManager.Request(Uri.parse(MODEL_URL))
   .setTitle("Sarvesh AI model")
   .setDescription("Qwen2.5 1.5B Q4_K_M for offline use")
   .setMimeType("application/octet-stream")
   .setAllowedOverMetered(true)
   .setAllowedOverRoaming(false)
   .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
   .setDestinationUri(Uri.fromFile(file))
  val id=(context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
  context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putLong(KEY_ID,id).apply()
  return id
 }
 fun savedDownloadId(context:Context)=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getLong(KEY_ID,-1L)
 fun query(context:Context,id:Long):ModelDownloadState?{
  if(id<0)return null
  val cursor:Cursor=(context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).query(DownloadManager.Query().setFilterById(id))?:return null
  cursor.use{
   if(!it.moveToFirst())return null
   fun int(c:String):Int{val i=it.getColumnIndex(c);return if(i>=0)it.getInt(i) else 0}
   fun long(c:String):Long{val i=it.getColumnIndex(c);return if(i>=0)it.getLong(i) else 0L}
   return ModelDownloadState(id,int(DownloadManager.COLUMN_STATUS),long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),int(DownloadManager.COLUMN_REASON))
  }
 }
 fun validateDownloadedModel(context:Context)=existingValidModel(context)
 private fun hasGgufHeader(file:File)=try{
  RandomAccessFile(file,"r").use{val magic=ByteArray(4);it.readFully(magic);magic.contentEquals(byteArrayOf(0x47,0x47,0x55,0x46))}
 }catch(_:Exception){false}
}
