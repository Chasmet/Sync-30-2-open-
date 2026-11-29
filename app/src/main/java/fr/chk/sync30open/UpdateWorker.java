package fr.chk.sync30open;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.*;
import java.util.concurrent.TimeUnit;

public class UpdateWorker extends Worker{
 public UpdateWorker(@NonNull Context c,@NonNull WorkerParameters p){super(c,p);}
 public static void schedule(Context c,boolean enabled,boolean wifi){
  WorkManager wm=WorkManager.getInstance(c);
  if(!enabled){wm.cancelUniqueWork("sync30-updates");return;}
  Constraints conditions=new Constraints.Builder().setRequiredNetworkType(wifi?NetworkType.UNMETERED:NetworkType.CONNECTED).build();
  PeriodicWorkRequest request=new PeriodicWorkRequest.Builder(UpdateWorker.class,12,TimeUnit.HOURS).setConstraints(conditions).build();
  wm.enqueueUniquePeriodicWork("sync30-updates",ExistingPeriodicWorkPolicy.UPDATE,request);
 }
 @NonNull @Override public Result doWork(){
  Context c=getApplicationContext();if(!c.getSharedPreferences(Updates.PREFS,0).getBoolean("auto",true))return Result.success();
  try{
   Updates.Release r=Updates.check(c);if(r==null)return Result.success();
   if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return Result.success();
   NotificationManager manager=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
   if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(new NotificationChannel("updates","Mises à jour Sync 30",NotificationManager.IMPORTANCE_DEFAULT));
   Intent i=new Intent(c,MainActivity.class).putExtra("settings",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
   PendingIntent p=PendingIntent.getActivity(c,1,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
   manager.notify(30,new NotificationCompat.Builder(c,"updates").setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Sync 30 : mise à jour disponible").setContentText("Version "+r.code+" — ouvrir les paramètres").setContentIntent(p).setAutoCancel(true).build());
   return Result.success();
  }catch(Exception e){return getRunAttemptCount()<3?Result.retry():Result.success();}
 }
}
