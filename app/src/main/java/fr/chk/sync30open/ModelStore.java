package fr.chk.sync30open;

import android.content.Context;
import android.net.Uri;
import org.json.JSONObject;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class ModelStore {
 static final String[] REQUIRED={"audio.onnx","encode.onnx","predict.onnx","decode.onnx","mel.bin"};
 static final long MAX_BYTES=6L*1024*1024*1024;
 private final Context context;
 private final File root;
 ModelStore(Context c){context=c;root=new File(c.getFilesDir(),"models/musetalk15");root.mkdirs();recover();}
 File active(){return new File(root,"active");}
 long activeBytes(){long total=0;File[] files=active().listFiles();if(files!=null)for(File f:files)if(f.isFile())total+=f.length();return total;}
 private File previous(){return new File(root,"previous");}
 private File swap(){return new File(root,"rollback-swap");}
 private synchronized void recover(){
  // Restore the old active model if interrupted during activation or rollback.
  if(!active().exists()){
   if(swap().exists())swap().renameTo(active());
   else if(previous().exists())previous().renameTo(active());
  }
  if(active().exists()&&swap().exists()&&!previous().exists())swap().renameTo(previous());
 }
 boolean hasPrevious(){try{validate(previous(),false);return true;}catch(Exception e){return false;}}
 synchronized void rollback()throws Exception{
  recover();
  if(swap().exists())throw new IOException("Récupération du moteur incomplète");
  validate(previous(),true);
  MuseTalk.validateGraphs(previous());
  if(!active().exists()){
   if(!previous().renameTo(active()))throw new IOException("Restauration impossible");
   return;
  }
  if(!active().renameTo(swap()))throw new IOException("Sauvegarde du moteur actif impossible");
  if(!previous().renameTo(active())){
   if(!swap().renameTo(active()))throw new IOException("Restauration interrompue, redémarrer l'application");
   throw new IOException("Restauration impossible");
  }
  if(!swap().renameTo(previous()))throw new IOException("Moteur restauré ; sauvegarde à récupérer au redémarrage");
 }
 synchronized void deleteAll()throws IOException{
  remove(active());remove(previous());remove(swap());
  File[] staging=root.listFiles();if(staging!=null)for(File f:staging)if(f.getName().startsWith("download-stage-")||f.getName().equals("bundle-stage")){remove(f);if(f.exists())throw new IOException("Suppression du téléchargement incomplète");}
  if(active().exists()||previous().exists()||swap().exists())throw new IOException("Suppression incomplète");
 }
 String version(){
  try{return manifest(active()).getString("version");}catch(Exception e){return "Non installé";}
 }
 boolean installed(){
  try{validate(active(),false);return true;}catch(Exception e){return false;}
 }
 static JSONObject manifest(File folder)throws Exception{
  File f=new File(folder,"manifest.json");
  if(!f.isFile()||f.length()>65536)throw new IOException("Manifeste absent ou trop grand");
  try(InputStream in=new FileInputStream(f);ByteArrayOutputStream out=new ByteArrayOutputStream()){
   byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
   return new JSONObject(out.toString("UTF-8"));
  }
 }
 static String sha(File f)throws Exception{
  MessageDigest md=MessageDigest.getInstance("SHA-256");
  try(InputStream in=new BufferedInputStream(new FileInputStream(f))){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
  StringBuilder s=new StringBuilder();for(byte b:md.digest())s.append(String.format(Locale.ROOT,"%02x",b&255));return s.toString();
 }
 static boolean allowed(String name){
  if(name.equals("manifest.json")||name.equals("mel.bin"))return true;
  for(String r:REQUIRED)if(r.endsWith(".onnx")&&(name.equals(r)||name.startsWith(r+".")))return name.matches("[A-Za-z0-9_.-]{1,160}");
  return false;
 }
 static void validate(File folder,boolean hash)throws Exception{
  JSONObject m=manifest(folder);
  if(m.getInt("schema")!=1||!"musetalk15".equals(m.getString("engine")))throw new IOException("Paquet incompatible");
  if(!m.getString("version").matches("[A-Za-z0-9._-]{1,64}"))throw new IOException("Version invalide");
  JSONObject members=m.getJSONObject("files");
  for(String r:REQUIRED)if(!members.has(r))throw new IOException("Module manquant: "+r);
  if(new File(folder,"mel.bin").length()!=201*80*4)throw new IOException("Filtres mel invalides");
  Iterator<String> it=members.keys();
  while(it.hasNext()){
   String n=it.next(); if(!allowed(n)||n.equals("manifest.json"))throw new IOException("Nom de module invalide");
   File f=new File(folder,n);String expected=members.getString(n);
   if(!f.isFile()||f.length()==0||!expected.matches("[a-fA-F0-9]{64}"))throw new IOException("Module absent: "+n);
   if(hash&&!sha(f).equalsIgnoreCase(expected))throw new IOException("SHA-256 incorrect: "+n);
  }
  File[] entries=folder.listFiles();
  if(entries!=null)for(File f:entries)if(!f.getName().equals("manifest.json")&&!members.has(f.getName()))throw new IOException("Fichier non déclaré");
 }
 synchronized void install(Uri uri)throws Exception{install(uri,new AtomicBoolean(false));}
 synchronized void install(Uri uri,AtomicBoolean cancel)throws Exception{
  recover();if(swap().exists())throw new IOException("Récupération du moteur incomplète");
  File stage=new File(root,"stage-"+UUID.randomUUID());if(!stage.mkdirs())throw new IOException("Stockage inaccessible");

  try{
   long total=0;Set<String> seen=new HashSet<>();
   try(InputStream in=context.getContentResolver().openInputStream(uri);ZipInputStream zip=new ZipInputStream(new BufferedInputStream(in))){
    ZipEntry e;byte[] b=new byte[65536];
    while((e=zip.getNextEntry())!=null){
     MediaPipeline.guard(cancel);
     String n=e.getName();
     if(e.isDirectory()||!allowed(n)||!seen.add(n)||seen.size()>30)throw new IOException("Archive non conforme");
     try(OutputStream out=new BufferedOutputStream(new FileOutputStream(new File(stage,n)))){
      int k;long nextCheck=0;while((k=zip.read(b))!=-1){
       MediaPipeline.guard(cancel);
       total+=k;if(total>MAX_BYTES)throw new IOException("Paquet trop volumineux");
       if(total>=nextCheck){if(root.getUsableSpace()<128L*1024*1024)throw new IOException("Stockage insuffisant ; modèle actif conservé");nextCheck=total+8L*1024*1024;}
       out.write(b,0,k);
      }
     }zip.closeEntry();
    }
   }
   activate(stage,cancel);
  }finally{remove(stage);}
 }
 synchronized void installComponents(Updates.ModelRelease release,AtomicBoolean cancel,Updates.Progress progress)throws Exception{
  recover();
  if(swap().exists())throw new IOException("Récupération du moteur incomplète");
  if(release.sha==null||!release.sha.matches("[a-fA-F0-9]{64}"))throw new IOException("Empreinte de modèle invalide");
  // A manifest hash identifies the exact immutable download, not just its version.
  File stage=new File(root,"download-stage-"+release.sha.toLowerCase(Locale.ROOT));
  File[] staging=root.listFiles();
  if(staging!=null)for(File f:staging)if(f.getName().startsWith("download-stage-")&&!f.equals(stage)){
   remove(f);if(f.exists())throw new IOException("Impossible de nettoyer une ancienne installation interrompue");
  }
  if(!stage.isDirectory()&&!stage.mkdirs())throw new IOException("Stockage inaccessible");
  // On cancellation, keep complete modules for retry. Only successful activation
  // renames the stage to active. Neither a partial model nor an invalid hash can activate.
  ModelComponents.fetch(context,release,stage,active(),cancel,progress);
  activate(stage,cancel);
 }
 static final String BUNDLE="musetalk";
 boolean bundled(){
  try(InputStream in=context.getAssets().open(BUNDLE+"/manifest.json")){return in.read()!=-1;}catch(IOException e){return false;}
 }
 synchronized void installBundled(AtomicBoolean cancel,Updates.Progress progress)throws Exception{
  if(installed())return;
  recover();
  if(swap().exists())throw new IOException("Récupération du moteur incomplète");
  File stage=new File(root,"bundle-stage");
  if(!stage.isDirectory()&&!stage.mkdirs())throw new IOException("Stockage inaccessible");
  try{
   byte[] buffer=new byte[65536];
   File mf=new File(stage,"manifest.json");
   try(InputStream in=context.getAssets().open(BUNDLE+"/manifest.json");OutputStream out=new FileOutputStream(mf)){
    int n,total=0;while((n=in.read(buffer))!=-1){MediaPipeline.guard(cancel);total+=n;if(total>65536)throw new IOException("Manifeste intégré trop grand");out.write(buffer,0,n);}
   }
   JSONObject index=manifest(stage),members=index.getJSONObject("files"),sizes=index.getJSONObject("sizes");
   if(index.getInt("schema")!=1||!"musetalk15".equals(index.getString("engine"))||members.length()>30||sizes.length()!=members.length())throw new IOException("Manifeste intégré invalide");
   long total=0,done=0;
   for(Iterator<String> it=members.keys();it.hasNext();){
    String name=it.next();long size=sizes.getLong(name);
    if(!allowed(name)||"manifest.json".equals(name)||size<=0||size>MAX_BYTES-total||!members.getString(name).matches("[0-9a-f]{64}"))throw new IOException("Module intégré invalide");
    total+=size;
   }
   for(Iterator<String> it=members.keys();it.hasNext();){
    MediaPipeline.guard(cancel);
    String name=it.next(),hash=members.getString(name);long size=sizes.getLong(name);
    File dest=new File(stage,name);
    if(dest.isFile()&&dest.length()==size&&sha(dest).equals(hash)){done+=size;progress.update((int)(done*95/total));continue;}
    if(dest.exists()&&!dest.delete())throw new IOException("Impossible de remplacer un module incomplet");
    if(stage.getUsableSpace()<size+128L*1024*1024)throw new IOException("Stockage insuffisant pour le moteur intégré");
    long copied=0;int lastPercent=-1;
    try(InputStream in=context.getAssets().open(BUNDLE+"/"+name);OutputStream out=new BufferedOutputStream(new FileOutputStream(dest))){
     int n;while((n=in.read(buffer))!=-1){MediaPipeline.guard(cancel);copied+=n;if(copied>size)throw new IOException("Taille du module intégré incorrecte");out.write(buffer,0,n);int percent=(int)((done+copied)*95/total);if(percent!=lastPercent){progress.update(percent);lastPercent=percent;}}
    }
    if(copied!=size||!sha(dest).equals(hash)){dest.delete();throw new IOException("Intégrité du module intégré incorrecte: "+name);}
    done+=size;
   }
   // Remove stale files left by an earlier bundled version; validate every member.
   File[] entries=stage.listFiles();if(entries!=null)for(File f:entries)if(!f.getName().equals("manifest.json")&&!members.has(f.getName()))remove(f);
   activate(stage,cancel);
  }finally{
   // Keep complete files for a retry if the local preparation was interrupted.
  }
 }
 private void activate(File stage,AtomicBoolean cancel)throws Exception{
   File backup=previous();
   MediaPipeline.guard(cancel);
   validate(stage,true);
   // Test actual ONNX graph loading and tensor contracts before activation.
   MediaPipeline.guard(cancel);
   MuseTalk.validateGraphs(stage);
   MediaPipeline.guard(cancel);
   if(backup.exists())remove(backup);
   if(backup.exists())throw new IOException("Impossible de supprimer l’ancienne sauvegarde");
   if(active().exists()&&!active().renameTo(backup))throw new IOException("Impossible de sauvegarder le moteur");
   if(!stage.renameTo(active())){
    if(backup.exists())backup.renameTo(active());
    throw new IOException("Activation impossible");
   }
   // Retain previous validated model for rollback, independent of the APK.
 }
 static void remove(File f){File[] children=f.listFiles();if(children!=null)for(File child:children)remove(child);if(f.exists())f.delete();}
}
