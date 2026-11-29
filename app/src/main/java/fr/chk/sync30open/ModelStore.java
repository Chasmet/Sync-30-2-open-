package fr.chk.sync30open;

import android.content.Context;
import android.net.Uri;
import org.json.JSONObject;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

final class ModelStore {
 static final String[] REQUIRED={"audio.onnx","encode.onnx","predict.onnx","decode.onnx","mel.bin"};
 static final long MAX_BYTES=6L*1024*1024*1024;
 private final Context context;
 private final File root;
 ModelStore(Context c){context=c;root=new File(c.getFilesDir(),"models/musetalk15");root.mkdirs();}
 File active(){return new File(root,"active");}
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
 void install(Uri uri)throws Exception{
  File stage=new File(root,"stage-"+UUID.randomUUID());if(!stage.mkdirs())throw new IOException("Stockage inaccessible");
  File backup=new File(root,"previous");
  try{
   long total=0;Set<String> seen=new HashSet<>();
   try(InputStream in=context.getContentResolver().openInputStream(uri);ZipInputStream zip=new ZipInputStream(new BufferedInputStream(in))){
    ZipEntry e;byte[] b=new byte[65536];
    while((e=zip.getNextEntry())!=null){
     String n=e.getName();
     if(e.isDirectory()||!allowed(n)||!seen.add(n)||seen.size()>30)throw new IOException("Archive non conforme");
     try(OutputStream out=new BufferedOutputStream(new FileOutputStream(new File(stage,n)))){
      int k;while((k=zip.read(b))!=-1){total+=k;if(total>MAX_BYTES)throw new IOException("Paquet trop volumineux");out.write(b,0,k);}
     }zip.closeEntry();
    }
   }
   validate(stage,true);
   // Test actual ONNX graph loading and tensor contracts before activation.
   MuseTalk.validateGraphs(stage);
   if(backup.exists())remove(backup);
   if(active().exists()&&!active().renameTo(backup))throw new IOException("Impossible de sauvegarder le moteur");
   if(!stage.renameTo(active())){
    if(backup.exists())backup.renameTo(active());
    throw new IOException("Activation impossible");
   }
   remove(backup);
  }finally{remove(stage);}
 }
 static void remove(File f){File[] children=f.listFiles();if(children!=null)for(File child:children)remove(child);if(f.exists())f.delete();}
}
