package fr.chk.sync30open;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {
 static final int PICK_VIDEO=10,PICK_AUDIO=11,PICK_MODEL=12,SAVE=13;
 static final int BG=0xff0b1021,PANEL=0xff19223c,CYAN=0xff31d7f3,PURPLE=0xffa16cff,WHITE=0xfff3f5ff,MUTED=0xffa4adc9;
 private LinearLayout content,nav;
 private ScrollView scroll;
 private SharedPreferences prefs;
 private ModelStore models;
 private final ExecutorService executor=Executors.newSingleThreadExecutor();
 private AtomicBoolean cancellation=new AtomicBoolean();
 private boolean busy,checking,installPermission,rendering;
 private final Handler renderHandler=new Handler(Looper.getMainLooper());
 private String seenJob="";
 private long missingRenderSince=0;
 private final Runnable pollRender=new Runnable(){public void run(){syncRenderState();renderHandler.postDelayed(this,800);}};
 private Uri video,audio,waveAudio;
 private float[] wavePeaks;
 private int waveStart,waveSeconds;
 private File result,pendingApk;
 private VideoView player;
 private MediaPlayer audioPlayer;
 private int page=0,seconds=5,videoStart=0,audioStart=0;
 private String engine="musetalk15",status="Prêt";
 private int percent=0;
 private ProgressBar progress;
 private TextView statusView;
 private Updates.Release available;
 private EditText vStartView,aStartView;
 @Override public void onCreate(Bundle state){
  super.onCreate(state);setContentView(R.layout.activity_main);
  prefs=getSharedPreferences(Updates.PREFS,0);models=new ModelStore(this);
  content=findViewById(R.id.content);nav=findViewById(R.id.navigation);scroll=findViewById(R.id.scroll);
  video=parse(prefs.getString("video",null));audio=parse(prefs.getString("audio",null));
  seconds=prefs.getInt("seconds",5);engine=prefs.getString("engine","musetalk15");
  videoStart=prefs.getInt("vstart",0);audioStart=prefs.getInt("astart",0);
  String saved=prefs.getString("result",null);if(saved!=null){File f=new File(getFilesDir(),"exports/"+new File(saved).getName());if(f.isFile())result=f;}
  if(getIntent().getBooleanExtra("settings",false))page=3;
  if(getIntent().getBooleanExtra("render",false)||RenderService.pending(this))page=1;
  syncRenderState();draw();
  UpdateWorker.schedule(this,prefs.getBoolean("auto",true),prefs.getBoolean("wifiOnly",true));
  if(!busy&&!models.installed()&&models.bundled()&&!prefs.getBoolean("skipBundled",false)){page=2;prepareBundled();}
 }
 @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);if(i.getBooleanExtra("render",false)){page=1;syncRenderState();draw();}else if(i.getBooleanExtra("settings",false)&&!busy){page=3;draw();}}
 @Override protected void onResume(){
  super.onResume();
  if(installPermission){installPermission=false;if(pendingApk!=null&&(Build.VERSION.SDK_INT<26||getPackageManager().canRequestPackageInstalls()))install(pendingApk);}
  long last=prefs.getLong("lastCheck",0);
  if(!busy&&!checking&&prefs.getBoolean("auto",true)&&System.currentTimeMillis()-last>15*60*1000L)checkUpdates(false);
 }
 @Override protected void onStart(){super.onStart();renderHandler.removeCallbacks(pollRender);renderHandler.post(pollRender);}
 @Override protected void onStop(){renderHandler.removeCallbacks(pollRender);super.onStop();stopPlayback();}
 @Override protected void onDestroy(){renderHandler.removeCallbacks(pollRender);cancellation.set(true);stopPlayback();executor.shutdownNow();super.onDestroy();}
 private Uri parse(String s){return s==null?null:Uri.parse(s);}
 private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
 private GradientDrawable bg(int color,int stroke,int radius){
  GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(1),stroke);return d;
 }
 private GradientDrawable accent(){
  GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xff087eb7,0xff7345d4});d.setCornerRadius(dp(18));return d;
 }
 private TextView text(String s,int size,int color,boolean bold){
  TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
 }
 private void space(LinearLayout box,int size){View v=new View(this);box.addView(v,new LinearLayout.LayoutParams(1,dp(size)));}
 private void heading(String s){content.addView(text(s,23,WHITE,true));space(content,12);}
 private LinearLayout card(){
  LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);c.setPadding(dp(15),dp(14),dp(15),dp(14));c.setBackground(bg(PANEL,0xff354568,17));
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);content.addView(c,lp);return c;
 }
 private Button button(String s,boolean primary,Runnable r){
  Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setTextColor(WHITE);b.setTextSize(15);b.setMinHeight(dp(48));b.setPadding(dp(12),dp(8),dp(12),dp(8));b.setBackground(primary?accent():bg(0xff202b47,0xff49628b,13));b.setOnClickListener(v->r.run());return b;
 }
 private void addButton(LinearLayout box,String s,boolean primary,Runnable r){
  Button b=button(s,primary,r);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);box.addView(b,lp);
 }
 private void stopPlayback(){
  if(player!=null){try{player.stopPlayback();}catch(Exception ignored){}player=null;}
  if(audioPlayer!=null){try{audioPlayer.release();}catch(Exception ignored){}audioPlayer=null;}
 }
 private void draw(){
  if(isFinishing()||isDestroyed())return;
  stopPlayback();content.removeAllViews();nav.removeAllViews();vStartView=aStartView=null;progress=null;statusView=null;
  String[] tabs={"Accueil","Sync","Modèles","Paramètres"};
  for(int i=0;i<tabs.length;i++){
   final int index=i;Button b=button(tabs[i],i==page,()->{if(busy&&!rendering){toast("Traitement en cours");return;}try{saveStarts();}catch(IllegalArgumentException e){toast(e.getMessage());return;}page=index;draw();});
   b.setTextSize(12);b.setPadding(0,dp(5),0,dp(5));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(46),1);lp.setMargins(dp(2),0,dp(2),0);nav.addView(b,lp);
  }
  if(page==0)home();else if(page==1)sync();else if(page==2)modelPage();else settings();
  scroll.post(()->scroll.scrollTo(0,0));
 }
 private void brand(){
  ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.logo);
  LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(100),dp(100));p.gravity=Gravity.CENTER;content.addView(logo,p);
  TextView name=text("Sync 30 Open",32,WHITE,true);name.setGravity(Gravity.CENTER);content.addView(name);
  TextView sub=text("Synchronisation labiale hors ligne",17,CYAN,true);sub.setGravity(Gravity.CENTER);content.addView(sub);
  TextView privacy=text("Aucune API de génération • Médias privés",13,MUTED,false);privacy.setGravity(Gravity.CENTER);content.addView(privacy);space(content,20);
 }
 private void home(){
  brand();LinearLayout c=card();
  c.addView(text("Importer les médias",19,WHITE,true));
  addButton(c,"Vidéo : "+name(video,"choisir"),false,()->pick(PICK_VIDEO,"video/*"));
  addButton(c,"Audio : "+name(audio,"choisir"),false,()->pick(PICK_AUDIO,"audio/*"));
  addButton(c,"Préparer la synchronisation",true,()->{page=1;draw();});
  LinearLayout recent=card();recent.addView(text("Projets récents",19,WHITE,true));
  File[] exports=new File(getFilesDir(),"exports").listFiles((dir,n)->n.endsWith(".mp4")&&!n.startsWith("Apercu-"));
  if(exports==null||exports.length==0)recent.addView(text("Aucun rendu enregistré",14,MUTED,false));
  else{Arrays.sort(exports,(a,b)->Long.compare(b.lastModified(),a.lastModified()));for(int i=0;i<Math.min(5,exports.length);i++){
   File f=exports[i];addButton(recent,f.getName(),false,()->{result=f;prefs.edit().putString("result",f.getName()).apply();page=1;draw();});
  }}
 }
 private void showVideo(LinearLayout box,Uri source){
  if(source==null)return;player=new VideoView(this);player.setVideoURI(source);
  MediaController controls=new MediaController(this);controls.setAnchorView(player);player.setMediaController(controls);
  final VideoView currentPlayer=player;player.setOnPreparedListener(mp->{if(player==currentPlayer)currentPlayer.seekTo(1);});
  player.setOnErrorListener((mp,a,b)->{toast("Vidéo illisible");return true;});
  box.addView(player,new LinearLayout.LayoutParams(-1,dp(210)));
 }
 private String name(Uri uri,String empty){
  if(uri==null)return empty;
  try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())return c.getString(0);}catch(Exception ignored){}
  return "Fichier sélectionné";
 }
 private void sync(){
  heading("Projet de synchronisation");
  LinearLayout input=card();input.addView(text("Vidéo originale",18,WHITE,true));showVideo(input,video);
  addButton(input,name(video,"Importer une vidéo"),false,()->pick(PICK_VIDEO,"video/*"));
  addButton(input,name(audio,"Importer un audio"),false,()->pick(PICK_AUDIO,"audio/*"));
  if(audio!=null){
   addButton(input,"Écouter l’audio sélectionné",false,()->{try{saveStarts();playAudio(audio);}catch(IllegalArgumentException e){toast(e.getMessage());}});
   if(audio.equals(waveAudio)&&waveStart==audioStart&&waveSeconds==seconds&&wavePeaks!=null)
    input.addView(new WaveformView(this,wavePeaks),new LinearLayout.LayoutParams(-1,dp(56)));
   addButton(input,"Afficher la forme d’onde du passage",false,()->{
    if(busy)return;
    try{saveStarts();}catch(IllegalArgumentException e){toast(e.getMessage());return;}
    final int start=audioStart,length=seconds,vs=videoStart;final Uri source=audio,clip=video;
    runTask("Lecture du passage audio",()->{
     long durationUs=length*1000000L;
     if(length==0){long am=MediaPipeline.duration(this,source),vm=clip==null?vs*1000L+15000L:MediaPipeline.duration(this,clip);ClipSpec spec=new ClipSpec(0,vs,start);durationUs=spec.pts(spec.resolveFrames(vm,am,false));}
     MediaPipeline.PCM pcm=new MediaPipeline(this).audioDuration(source,start,durationUs,cancellation);
     wavePeaks=WaveformView.peaks(pcm.stereo,180);waveAudio=source;waveStart=start;waveSeconds=length;
     report(100,"Forme d’onde du passage de "+start+" à "+(start+durationUs/1000000.0)+" s");
    },null);
   });
  }
  LinearLayout settings=card();settings.addView(text("Durée de génération",18,WHITE,true));
  RadioGroup rg=new RadioGroup(this);rg.setOrientation(RadioGroup.HORIZONTAL);
  for(int d:new int[]{5,10,15,16}){
   RadioButton b=new RadioButton(this);b.setText(d==16?"Auto":d+" s");b.setTextColor(WHITE);b.setId(d);rg.addView(b,new RadioGroup.LayoutParams(0,-2,1));
  }
  rg.check(seconds==0?16:seconds);rg.setOnCheckedChangeListener((g,id)->{seconds=id==16?0:id;prefs.edit().putInt("seconds",seconds).apply();});settings.addView(rg);
  settings.addView(text("Auto : durée commune restante, jusqu’à 15 s (ex. 9,8 s).",13,MUTED,false));
  settings.addView(text("Début vidéo (secondes)",14,MUTED,false));vStartView=number(videoStart);settings.addView(vStartView);
  settings.addView(text("Début audio (secondes)",14,MUTED,false));aStartView=number(audioStart);settings.addView(aStartView);
  space(settings,8);settings.addView(text("Moteur neuronal",16,WHITE,true));
  Spinner spin=new Spinner(this);String[] engines={"MuseTalk 1.5 — qualité","NanoAvatar — portage indisponible"};
  ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,engines);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);spin.setAdapter(adapter);
  spin.setSelection(engine.equals("nanoavatar")?1:0);
  spin.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
   public void onItemSelected(android.widget.AdapterView<?> p,View v,int i,long id){engine=i==0?"musetalk15":"nanoavatar";prefs.edit().putString("engine",engine).apply();}
   public void onNothingSelected(android.widget.AdapterView<?> p){}
  });settings.addView(spin);
  settings.addView(text("Sortie MP4 • 25 images/s • "+(prefs.getBoolean("export720",false)?"720p":"1080p"),13,MUTED,false));
  LinearLayout actions=card();statusPanel(actions);
  addButton(actions,"Prévisualiser 3 secondes",false,()->render(true));
  addButton(actions,"Démarrer la synchronisation",true,()->render(false));
  if(busy)addButton(actions,"Annuler",false,()->cancelCurrent());
  if(result!=null&&result.isFile()){
   LinearLayout r=card();r.addView(text("Résultat : "+result.getName(),17,WHITE,true));
   // Keep a single player instance for lifecycle cleanup.
   addButton(r,"Comparer l’original et le rendu",false,()->compareResult());
   addButton(r,"Ouvrir le MP4 dans un lecteur",false,()->{
    stopPlayback();Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(this,getPackageName()+".files",result),"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);try{startActivity(i);}catch(Exception ex){toast("Aucun lecteur vidéo disponible");}
   });
   addButton(r,"Enregistrer dans la galerie",true,()->saveExport());
   addButton(r,"Partager le MP4",false,()->share());
  }
 }
 private void compareResult(){
  stopPlayback();
  final File output=result;
  String stored=prefs.getString("source:"+output.getName(),null);
  if(stored==null){toast("Source originale non enregistrée pour cet ancien rendu");return;}
  Uri original=Uri.parse(stored);
  int offset=prefs.getInt("offset:"+output.getName(),0);
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
  VideoView screen=new VideoView(this);box.addView(screen,new LinearLayout.LayoutParams(-1,dp(255)));
  android.widget.ToggleButton toggle=new android.widget.ToggleButton(this);
  toggle.setTextOn("Résultat IA");toggle.setTextOff("Original");toggle.setChecked(false);toggle.setText("Original");box.addView(toggle);
  int[] previousBase={offset};
  Runnable change=()->{
   int delta=Math.max(0,screen.getCurrentPosition()-previousBase[0]);
   int length=prefs.getInt("length:"+output.getName(),3)*1000;
   if(delta>=length)delta=0;
   previousBase[0]=toggle.isChecked()?0:offset;
   final int position=previousBase[0]+delta;
   screen.setOnPreparedListener(mp->{screen.seekTo(position);screen.start();});
   screen.setVideoURI(toggle.isChecked()?Uri.fromFile(output):original);
  };
  toggle.setOnCheckedChangeListener((b,on)->change.run());
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Comparaison avant / après").setView(box).setPositiveButton("Fermer",null).create();
  dialog.setOnDismissListener(d->screen.stopPlayback());dialog.show();change.run();
 }
 private EditText number(int initial){EditText e=new EditText(this);e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);e.setSingleLine(true);e.setText(String.valueOf(initial));e.setTextColor(WHITE);return e;}
 private void saveStarts(){
  if(vStartView==null||aStartView==null)return;
  try{videoStart=Integer.parseInt(vStartView.getText().toString());audioStart=Integer.parseInt(aStartView.getText().toString());if(videoStart<0||audioStart<0)throw new NumberFormatException();}
  catch(NumberFormatException e){throw new IllegalArgumentException("Débuts vidéo et audio invalides");}
  prefs.edit().putInt("vstart",videoStart).putInt("astart",audioStart).apply();
 }
 private void statusPanel(LinearLayout c){
  statusView=text(status,14,CYAN,false);c.addView(statusView);
  progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);progress.setProgress(Math.max(0,percent));progress.setIndeterminate(percent<0);c.addView(progress,new LinearLayout.LayoutParams(-1,dp(10)));
 }
 private void modelPage(){
  heading("Moteurs IA locaux");
  LinearLayout hardware=card();hardware.addView(text("Compatibilité matérielle",20,WHITE,true));hardware.addView(text(DeviceProfile.describe(this),14,MUTED,false));
  LinearLayout n=card();n.addView(text("NanoAvatar",20,WHITE,true));n.addView(text("Poids labiaux sous licence CC BY-NC 4.0. Le générateur compatible avec cet appareil reste indisponible.",14,MUTED,false));
  LinearLayout m=card();m.addView(text("MuseTalk 1.5",20,WHITE,true));
  m.addView(text("Version : "+models.version()+"\nTaille installée : "+DeviceProfile.gib(models.activeBytes())+" Gio\n"+(models.bundled()?"Moteur fourni dans cet APK, préparation sans Internet.":"Moteur disponible en téléchargement intégré."),14,MUTED,false));
  if(!models.installed()&&models.bundled())addButton(m,"Préparer le moteur inclus (hors ligne)",true,()->prepareBundled());
  addButton(m,"Importer un modèle depuis un ZIP",false,()->{
   if(busy)return;new AlertDialog.Builder(this).setTitle("Installer un modèle").setMessage("Importer uniquement un paquet de confiance. Vérification SHA-256 interne et chargement ONNX avant activation. Le paquet sélectionné doit être compatible avec Sync 30 Open.").setNegativeButton("Annuler",null).setPositiveButton("Choisir",(d,w)->pick(PICK_MODEL,"application/zip")).show();
  });
  addButton(m,models.installed()?"Vérifier les mises à jour du modèle":"Télécharger MuseTalk",true,()->checkModel());
  if(models.hasPrevious())addButton(m,"Restaurer le modèle précédent",false,()->{
   if(!busy)new AlertDialog.Builder(this).setTitle("Restaurer MuseTalk ?").setMessage("La version précédente sera vérifiée avant activation. Les projets et exports restent intacts.").setNegativeButton("Annuler",null).setPositiveButton("Restaurer",(d,w)->runTask("Vérification du modèle précédent",()->{models.rollback();report(100,"Modèle précédent restauré");},()->page=2)).show();
  });
  if(models.installed()||models.hasPrevious())addButton(m,"Supprimer le moteur installé",false,()->new AlertDialog.Builder(this).setTitle("Supprimer MuseTalk ?").setMessage("Les deux versions du moteur seront supprimées. Les vidéos et projets sont conservés.").setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(d,w)->{if(!busy)runTask("Suppression du moteur",()->{models.deleteAll();prefs.edit().putBoolean("skipBundled",true).apply();report(100,"Modèles supprimés");},()->page=2);}).show());
  LinearLayout p=card();statusPanel(p);if(busy)addButton(p,rendering?"Annuler le rendu":"Annuler le téléchargement",false,()->cancelCurrent());
 }
 private void settings(){
  heading("Paramètres");LinearLayout u=card();u.addView(text("Mise à jour automatique",20,WHITE,true));
  u.addView(text("Version installée : "+BuildConfig.VERSION_NAME+" ("+BuildConfig.VERSION_CODE+")",14,MUTED,false));
  u.addView(text("Version disponible : "+(available==null?"non détectée":available.code),14,MUTED,false));
  if(available!=null)u.addView(text(available.notes,13,MUTED,false));
  Switch auto=new Switch(this);auto.setText("Vérification automatique");auto.setChecked(prefs.getBoolean("auto",true));u.addView(auto);
  auto.setOnCheckedChangeListener((b,on)->{prefs.edit().putBoolean("auto",on).apply();UpdateWorker.schedule(this,on,prefs.getBoolean("wifiOnly",true));if(on&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},50);});
  Switch wifi=new Switch(this);wifi.setText("Wi-Fi uniquement");wifi.setChecked(prefs.getBoolean("wifiOnly",true));u.addView(wifi);
  wifi.setOnCheckedChangeListener((b,on)->{prefs.edit().putBoolean("wifiOnly",on).apply();UpdateWorker.schedule(this,prefs.getBoolean("auto",true),on);});
  addButton(u,"Vérifier les mises à jour",false,()->checkUpdates(true));
  if(available!=null)addButton(u,"Télécharger et installer",true,()->downloadUpdate());
  statusPanel(u);if(busy)addButton(u,"Annuler",false,()->cancelCurrent());
  LinearLayout s=card();s.addView(text("Traitement hors ligne",19,WHITE,true));s.addView(text("Le réseau ne sert qu'aux mises à jour. Le rendu est local. Les modèles et exports sont conservés lors des mises à jour compatibles.",14,MUTED,false));
  addButton(s,"Gérer les moteurs IA",false,()->{if(!busy){page=2;draw();}});
  Switch eco=new Switch(this);eco.setText("Économie de batterie · un seul cœur IA");eco.setChecked(prefs.getBoolean("eco",false));s.addView(eco);
  eco.setOnCheckedChangeListener((b,on)->prefs.edit().putBoolean("eco",on).apply());
  Switch res=new Switch(this);res.setText("Limiter l’export à 720p");res.setChecked(prefs.getBoolean("export720",false));s.addView(res);
  res.setOnCheckedChangeListener((b,on)->prefs.edit().putBoolean("export720",on).apply());
  addButton(s,"Vider le cache temporaire",false,()->{
   if(!busy)runTask("Nettoyage du cache",()->{
    for(String dir:new String[]{"model-download","updates"})ModelStore.remove(new File(getCacheDir(),dir));
    File[] renders=getCacheDir().listFiles((d,name)->name.startsWith("render-"));
    if(renders!=null)for(File f:renders)ModelStore.remove(f);
    pendingApk=null;report(100,"Cache vidé");
   },null);
  });
  LinearLayout about=card();about.addView(text("À propos",19,WHITE,true));about.addView(text("Sync 30 Open — version de développement. MuseTalk nécessite un paquet vérifié. Aucun rendu n'est garanti avant validation matérielle.",14,MUTED,false));
 }
 private void pick(int code,String type){
  if(busy){toast("Traitement en cours");return;}
  Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
  if(code==PICK_MODEL)i.setType("*/*");startActivityForResult(i,code);
 }
 @Override protected void onActivityResult(int request,int resultCode,Intent data){
  super.onActivityResult(request,resultCode,data);if(resultCode!=RESULT_OK||data==null||data.getData()==null)return;
  Uri uri=data.getData();
  if(request==SAVE){copyExport(uri);return;}
  if(request==PICK_MODEL){installModel(uri);return;}
  if(request!=PICK_VIDEO&&request!=PICK_AUDIO)return;
  try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
  if(request==PICK_VIDEO){video=uri;prefs.edit().putString("video",uri.toString()).apply();}
  else{audio=uri;prefs.edit().putString("audio",uri.toString()).apply();}draw();
 }
 private void playAudio(Uri uri){
  try{stopPlayback();audioPlayer=new MediaPlayer();audioPlayer.setDataSource(this,uri);final int start=audioStart,length=seconds==0?15:seconds;
   audioPlayer.setOnPreparedListener(mp->{
    if(mp!=audioPlayer)return;
    long ms=(long)start*1000;
    if(ms>=mp.getDuration()){toast("Début situé après la fin de l’audio");stopPlayback();return;}
    mp.setOnSeekCompleteListener(ready->{
     if(ready!=audioPlayer)return;
     ready.start();
     new Handler(Looper.getMainLooper()).postDelayed(()->{if(audioPlayer==ready)stopPlayback();},length*1000L);
    });
    mp.seekTo((int)ms);
   });audioPlayer.prepareAsync();}catch(Exception e){toast("Audio illisible : "+e.getMessage());}
 }
 private interface Task{void run()throws Exception;}
 private void runTask(String initial,Task task,Runnable finished){
  if(busy){toast("Une opération est déjà en cours");return;}
  busy=true;cancellation=new AtomicBoolean();status=initial;percent=-1;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);draw();
  executor.execute(()->{
   String error=null;try{task.run();}catch(Exception|LinkageError|OutOfMemoryError e){error=e.getClass().getSimpleName()+": "+String.valueOf(e.getMessage());}
   final String message=error;
   runOnUiThread(()->{busy=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);if(message!=null){status=message;percent=0;toast(message);}else if(percent<100){percent=100;}
    if(!isDestroyed()){if(message==null&&finished!=null)finished.run();draw();}
   });
  });
 }
 private void report(int pct,String msg){
  runOnUiThread(()->{if(isDestroyed())return;percent=pct;status=msg;if(statusView!=null)statusView.setText(msg);if(progress!=null){progress.setIndeterminate(pct<0);if(pct>=0)progress.setProgress(pct);}});
 }
 private void render(boolean preview){
  if(busy)return;
  if(video==null||audio==null){toast("Choisir la vidéo et l'audio");return;}
  if(!engine.equals("musetalk15")){toast("NanoAvatar non disponible sur ce matériel");return;}
  if(!models.installed()){page=2;draw();if(models.bundled())prepareBundled();else checkModel();return;}
  ClipSpec spec;try{saveStarts();spec=new ClipSpec(seconds,videoStart,audioStart);}catch(Exception e){toast(e.getMessage());return;}
  try{
   if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},51);
   RenderService.enqueue(this,video,audio,spec,preview);
   rendering=true;busy=true;status="Préparation du rendu local";percent=0;draw();
  }catch(Exception e){toast(e.getMessage());}
 }
 private void cancelCurrent(){
  if(rendering||RenderService.pending(this)){try{RenderService.requestCancel(this);}catch(Exception e){toast(e.getMessage());}}
  else cancellation.set(true);
 }
 private void syncRenderState(){
  SharedPreferences job=RenderService.state(this);
  String id=job.getString("id",""),state=job.getString("state","");
  if(id.isEmpty())return;
  if(RenderService.pending(this)){
   if(!rendering&&busy)return;
   // If Android explicitly terminated the service, do not leave a permanently busy UI.
   if(!RenderService.activeOrStarting){
    if(isFinishing())return;
    long now=SystemClock.elapsedRealtime();if(missingRenderSince==0)missingRenderSince=now;
    if(now-missingRenderSince<10000){rendering=true;busy=true;return;}
    job.edit().putString("state","failed").putString("message","Rendu interrompu par Android. Relancer le projet.").commit();
    state="failed";
   }else{
    missingRenderSince=0;boolean changed=!rendering;rendering=true;busy=true;seenJob=id;
    status=job.getString("message","Rendu local en cours");percent=job.getInt("percent",0);
    if(changed)draw();else{if(statusView!=null)statusView.setText(status);if(progress!=null){progress.setIndeterminate(false);progress.setProgress(percent);}}
    return;
   }
  }
  if(rendering||!id.equals(seenJob)){
   if(busy&&!rendering)return;
   missingRenderSince=0;rendering=false;busy=false;seenJob=id;
   status=job.getString("message","Prêt");percent=job.getInt("percent",0);
   if("done".equals(state)){
    File f=new File(getFilesDir(),"exports/"+new File(job.getString("result","")).getName());
    if(f.isFile())result=f;
   }
   draw();
  }
 }
 private void prepareBundled(){
  if(busy||models.installed()||!models.bundled())return;
  runTask("Préparation locale du moteur inclus",()->{models.installBundled(cancellation,p->report(p,"Préparation hors ligne · "+p+" %"));prefs.edit().putBoolean("skipBundled",false).apply();report(100,"MuseTalk prêt sans téléchargement");},()->page=0);
 }
 private void installModel(Uri uri){runTask("Vérification du paquet IA (peut être volumineux)",()->{models.install(uri,cancellation);report(100,"Paquet installé ; rendu à valider");},()->page=2);}
 private void checkModel(){
  if(busy)return;final Updates.ModelRelease[] found=new Updates.ModelRelease[1];
  runTask("Recherche du moteur",()->{found[0]=Updates.model(this);report(100,"Catalogue vérifié");},()->{
   Updates.ModelRelease r=found[0];if(r==null){toast("Aucun paquet compatible publié");return;}
   if(Updates.compareVersion(r.version,models.version())<=0){toast("Moteur déjà à jour");return;}
   new AlertDialog.Builder(this).setTitle("MuseTalk "+r.version).setMessage("Modèle CPU de référence · "+android.text.format.Formatter.formatFileSize(this,r.bytes)+". Performances sur cet appareil à vérifier. Les fichiers inchangés sont réutilisés.").setNegativeButton("Annuler",null).setPositiveButton("Télécharger",(d,w)->{
    runTask("Téléchargement du modèle",()->{File f=new File(getCacheDir(),"model-download/musetalk.zip");
     if(r.components){
      models.installComponents(r,cancellation,p->report(p,"Installation MuseTalk · "+p+" %"));
      report(100,"MuseTalk installé");return;
     }
     try{Updates.download(this,r.url,r.sha,f,ModelStore.MAX_BYTES,cancellation,p->report(p,"Téléchargement du moteur"));models.install(Uri.fromFile(f),cancellation);report(100,"Moteur installé");}finally{f.delete();}
    },()->page=2);
   }).show();
  });
 }
 private void checkUpdates(boolean manual){
  if(checking||busy)return;checking=true;prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
  executor.execute(()->{Updates.Release r=null;String error=null;try{r=Updates.check(this);}catch(Exception e){error=e.getMessage();}
   final Updates.Release next=r;final String problem=error;runOnUiThread(()->{checking=false;if(isDestroyed())return;available=next;if(manual)toast(problem!=null?problem:next==null?"Aucune mise à jour disponible":"Nouvelle version "+next.code);if(next!=null&&!manual)toast("Mise à jour disponible dans Paramètres");if(page==3&&!busy)draw();});
  });
 }
 private void downloadUpdate(){
  if(available==null||busy)return;Updates.Release r=available;
  runTask("Téléchargement APK",()->{pendingApk=Updates.apk(this,r,cancellation,p->report(p,"Téléchargement APK"));report(100,"Signature et SHA-256 vérifiés");},()->install(pendingApk));
 }
 private void install(File apk){
  if(apk==null)return;
  if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
   installPermission=true;startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())));return;
  }
  try{startActivity(Updates.installer(this,apk));}catch(Exception e){toast("Installateur indisponible");}
 }
 private void saveExport(){
  if(result==null||busy)return;
  if(Build.VERSION.SDK_INT>=29){
   File f=result;runTask("Enregistrement galerie",()->{
    ContentValues v=new ContentValues();v.put(MediaStore.Video.Media.DISPLAY_NAME,f.getName());v.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");v.put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/Sync30");v.put(MediaStore.Video.Media.IS_PENDING,1);
    Uri uri=getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,v);if(uri==null)throw new IOException("Galerie inaccessible");
    try{copy(f,uri);ContentValues done=new ContentValues();done.put(MediaStore.Video.Media.IS_PENDING,0);getContentResolver().update(uri,done,null,null);}catch(Exception e){getContentResolver().delete(uri,null,null);throw e;}
    report(100,"Enregistré dans Movies/Sync30");
   },()->toast("Vidéo enregistrée"));
  }else{
   Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("video/mp4").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,result.getName());startActivityForResult(i,SAVE);
  }
 }
 private void copyExport(Uri uri){File f=result;if(f!=null)runTask("Export du MP4",()->{copy(f,uri);report(100,"MP4 enregistré");},null);}
 private void copy(File f,Uri uri)throws Exception{
  try(InputStream in=new FileInputStream(f);OutputStream out=getContentResolver().openOutputStream(uri,"w")){if(out==null)throw new IOException("Destination inaccessible");byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){MediaPipeline.guard(cancellation);out.write(b,0,n);}}
 }
 private void share(){
  if(result==null)return;Uri u=FileProvider.getUriForFile(this,getPackageName()+".files",result);
  Intent i=new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM,u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(Intent.createChooser(i,"Partager la vidéo"));
 }
 private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
}
