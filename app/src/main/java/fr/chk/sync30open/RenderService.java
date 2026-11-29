package fr.chk.sync30open;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import androidx.core.app.NotificationCompat;
import java.io.File;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** User-initiated local render. Never tied to a visible Activity. */
public final class RenderService extends Service {
 static final String STATE="sync30_render",CHANNEL="sync30_render_progress";
 static final String START="fr.chk.sync30open.RENDER",CANCEL="fr.chk.sync30open.CANCEL";
 static final int NOTIFICATION=301;
 static volatile boolean activeOrStarting;
 private final AtomicBoolean cancel=new AtomicBoolean();
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private final Handler main=new Handler(Looper.getMainLooper());
 private boolean working;
 private NotificationManager nm;
 static SharedPreferences state(Context c){return c.getSharedPreferences(STATE,MODE_PRIVATE);}
 static boolean pending(Context c){String s=state(c).getString("state","");return "pending".equals(s)||"running".equals(s);}
 static synchronized void enqueue(Context c,Uri video,Uri audio,ClipSpec spec,boolean preview)throws Exception{
  if(activeOrStarting||pending(c))throw new IllegalStateException("Un rendu est déjà en cours");
  String id=UUID.randomUUID().toString();
  if(!state(c).edit().clear().putString("id",id).putString("state","pending").putString("video",video.toString()).putString("audio",audio.toString()).putInt("seconds",spec.seconds).putInt("vstart",spec.videoStart).putInt("astart",spec.audioStart).putBoolean("preview",preview).putInt("percent",0).putString("message","Préparation du rendu local").commit())throw new IllegalStateException("Impossible d'enregistrer le projet");
  activeOrStarting=true;
  try{
   Intent i=new Intent(c,RenderService.class).setAction(START).putExtra("id",id);
   if(Build.VERSION.SDK_INT>=26)c.startForegroundService(i);else c.startService(i);
  }catch(Exception e){activeOrStarting=false;state(c).edit().putString("state","failed").putString("message",e.toString()).commit();throw e;}
 }
 static void requestCancel(Context c){
  if(activeOrStarting)c.startService(new Intent(c,RenderService.class).setAction(CANCEL));
  else if(pending(c))state(c).edit().putString("state","failed").putString("message","Rendu interrompu").commit();
 }
 @Override public void onCreate(){
  super.onCreate();activeOrStarting=true;nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
  if(Build.VERSION.SDK_INT>=26){
   NotificationChannel ch=new NotificationChannel(CHANNEL,"Synchronisation vidéo",NotificationManager.IMPORTANCE_LOW);
   ch.setDescription("Progression du calcul IA local");nm.createNotificationChannel(ch);
  }
 }
 private Notification notification(String message,int pct,boolean running){
  Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("render",true);
  PendingIntent pi=PendingIntent.getActivity(this,1,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
  NotificationCompat.Builder b=new NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
   .setContentTitle("Sync 30 Open").setContentText(message).setStyle(new NotificationCompat.BigTextStyle().bigText(message))
   .setContentIntent(pi).setOnlyAlertOnce(true).setOngoing(running).setAutoCancel(!running);
  if(running){
   Intent stop=new Intent(this,RenderService.class).setAction(CANCEL);
   b.setProgress(100,Math.max(0,pct),pct<0).addAction(android.R.drawable.ic_menu_close_clear_cancel,"Annuler",PendingIntent.getService(this,2,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
  }
  return b.build();
 }
 @Override public int onStartCommand(Intent intent,int flags,int startId){
  if(intent!=null&&CANCEL.equals(intent.getAction())){
   cancel.set(true);
   if(!working){state(this).edit().putString("state","failed").putString("message","Rendu annulé").commit();stopSelf();}
   return START_NOT_STICKY;
  }
  if(working)return START_REDELIVER_INTENT;
  SharedPreferences job=state(this);
  if(!pending(this)){stopSelf();return START_NOT_STICKY;}
  startForeground(NOTIFICATION,notification("Préparation du rendu local",0,true));
  working=true;cancel.set(false);
  job.edit().putString("state","running").putString("message","Préparation du rendu local").putInt("percent",0).commit();
  worker.execute(()->render(job));
  return START_REDELIVER_INTENT;
 }
 private void render(SharedPreferences job){
  String terminal="done",message="MP4 disponible";
  File result=null;
  try{
   Uri v=Uri.parse(job.getString("video","")),a=Uri.parse(job.getString("audio",""));
   ClipSpec spec=new ClipSpec(job.getInt("seconds",5),job.getInt("vstart",0),job.getInt("astart",0));
   boolean preview=job.getBoolean("preview",false);
   ModelStore models=new ModelStore(this);
   if(!models.installed())throw new IllegalStateException("Moteur local absent");
   final long[] last={0};
   result=new MediaPipeline(this).render(v,a,spec,models.active(),preview,cancel,(pct,msg)->{
    long now=SystemClock.elapsedRealtime();
    if(pct==100||now-last[0]>=750){last[0]=now;job.edit().putInt("percent",pct).putString("message",msg).apply();try{nm.notify(NOTIFICATION,notification(msg,pct,true));}catch(SecurityException ignored){}}
   });
   getSharedPreferences(Updates.PREFS,MODE_PRIVATE).edit().putString("result",result.getName())
    .putString("source:"+result.getName(),v.toString()).putInt("offset:"+result.getName(),(int)Math.min(Integer.MAX_VALUE,(long)spec.videoStart*1000))
    .putInt("length:"+result.getName(),(int)((MediaPipeline.duration(this,Uri.fromFile(result))+999L)/1000L)).commit();
   message=job.getString("message","MP4 disponible");
  }catch(Exception|LinkageError|OutOfMemoryError e){terminal=cancel.get()?"cancelled":"failed";message=cancel.get()?"Rendu annulé":e.getClass().getSimpleName()+": "+e.getMessage();}
  job.edit().putString("state",terminal).putString("message",message).putInt("percent","done".equals(terminal)?100:0).putString("result",result==null?"":result.getName()).commit();
  final String finalMessage=message;
  main.post(()->{working=false;stopForeground(true);try{nm.notify(NOTIFICATION,notification(finalMessage,0,false));}catch(SecurityException ignored){}finally{stopSelf();}});
 }
 @Override public void onDestroy(){cancel.set(true);worker.shutdownNow();activeOrStarting=false;super.onDestroy();}
 @Override public IBinder onBind(Intent i){return null;}
}
