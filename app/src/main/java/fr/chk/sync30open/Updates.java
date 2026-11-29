package fr.chk.sync30open;

import android.content.*;
import android.content.pm.*;
import android.net.*;
import android.os.Build;
import androidx.core.content.FileProvider;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class Updates {
 static final String REPO="Chasmet/Sync-30-2-open-";
 static final String LATEST="https://api.github.com/repos/"+REPO+"/releases/latest";
 static final String CATALOG="https://raw.githubusercontent.com/"+REPO+(BuildConfig.DEBUG?"/android-development/":"/main/")+"models/catalog.json";
 static final String PREFS="sync30";
 interface Progress{void update(int percent);}
 static class Release{
  final int code;final String notes,apk,sha;
  Release(int c,String n,String a,String s){code=c;notes=n;apk=a;sha=s;}
 }
 static class ModelRelease{
  final String version,url,sha; final long bytes; final boolean components;
  ModelRelease(String v,String u,String s,long size,boolean split){version=v;url=u;sha=s;bytes=size;components=split;}
 }
 static boolean wifi(Context c){
  ConnectivityManager m=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);
  NetworkInfo info=m.getActiveNetworkInfo();
  return info!=null&&info.isConnected()&&info.getType()==ConnectivityManager.TYPE_WIFI;
 }
 static void requireNetwork(Context c)throws IOException{
  if(c.getSharedPreferences(PREFS,0).getBoolean("wifiOnly",true)&&!wifi(c))throw new IOException("Wi-Fi requis pour les téléchargements et mises à jour.");
 }
 static HttpURLConnection connection(String url)throws IOException{
  URL u=new URL(url);
  for(int i=0;i<6;i++){
   String host=u.getHost().toLowerCase(Locale.ROOT);
   if(!"https".equals(u.getProtocol())||u.getUserInfo()!=null||
      !Arrays.asList("api.github.com","github.com","raw.githubusercontent.com","objects.githubusercontent.com","release-assets.githubusercontent.com","github-releases.githubusercontent.com").contains(host))throw new IOException("URL de téléchargement non autorisée");
   HttpURLConnection c=(HttpURLConnection)u.openConnection();
   c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(30000);
   c.setRequestProperty("User-Agent","Sync30Open/Android");c.setRequestProperty("Accept","application/vnd.github+json, application/octet-stream");
   int status=c.getResponseCode();
   if(status>=300&&status<400){String target=c.getHeaderField("Location");c.disconnect();if(target==null)throw new IOException("Redirection invalide");u=new URL(u,target);continue;}
   if(status!=200){c.disconnect();throw new IOException("GitHub HTTP "+status);}
   return c;
  }
  throw new IOException("Trop de redirections");
 }
 static String text(String url,int max)throws IOException{
  HttpURLConnection c=connection(url);
  try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
   byte[] b=new byte[4096];int n;
   while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("Réponse trop grande");out.write(b,0,n);}
   return out.toString("UTF-8");
  }finally{c.disconnect();}
 }
 static Release check(Context c)throws Exception{
  requireNetwork(c);JSONObject j;
  try{j=new JSONObject(text(LATEST,2*1024*1024));}catch(IOException e){if("GitHub HTTP 404".equals(e.getMessage()))return null;throw e;}
  if(j.optBoolean("draft")||j.optBoolean("prerelease"))return null;
  String tag=j.getString("tag_name");if(!tag.matches("v[0-9]+"))throw new IOException("Tag de version non reconnu");
  int code=Integer.parseInt(tag.substring(1));if(code<=BuildConfig.VERSION_CODE)return null;
  JSONArray assets=j.getJSONArray("assets");String apk=null,hash=null,hashUrl=null;
  for(int i=0;i<assets.length();i++){
   JSONObject a=assets.getJSONObject(i);String n=a.getString("name");
   if("sync30.apk".equals(n)){
    apk=a.getString("browser_download_url");
    String d=a.optString("digest");if(d.matches("sha256:[a-fA-F0-9]{64}"))hash=d.substring(7);
   }
   if("sync30.apk.sha256".equals(n))hashUrl=a.getString("browser_download_url");
  }
  if(apk==null)throw new IOException("APK manquant dans la Release");
  if(hash==null&&hashUrl!=null){String value=text(hashUrl,4096).trim();hash=value.split("\\s+")[0];}
  if(hash==null||!hash.matches("[a-fA-F0-9]{64}"))throw new IOException("SHA-256 APK non publié");
  return new Release(code,j.optString("body",""),apk,hash);
 }
 static ModelRelease model(Context c)throws Exception{
  requireNetwork(c);JSONObject data=new JSONObject(text(CATALOG,262144));
  if(data.getInt("schema")!=1)throw new IOException("Catalogue incompatible");
  JSONArray a=data.getJSONArray("models");ModelRelease best=null;
  for(int i=0;i<a.length();i++){
   JSONObject j=a.getJSONObject(i);if(!"musetalk15".equals(j.getString("engine")))continue;
   String version=j.getString("version"),sha=j.getString("sha256");
   if(!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+")||!sha.matches("[a-fA-F0-9]{64}"))throw new IOException("Catalogue invalide");
   if(best==null||compareVersion(version,best.version)>0)best=new ModelRelease(version,j.getString("url"),sha,j.optLong("bytes",0),"components".equals(j.optString("format")));
  }
  return best;
 }
 static int compareVersion(String a,String b){
  if(!b.matches("[0-9]+\\.[0-9]+\\.[0-9]+"))return 1;
  String[] x=a.split("\\."),y=b.split("\\.");
  for(int i=0;i<3;i++){int n=Integer.compare(Integer.parseInt(x[i]),Integer.parseInt(y[i]));if(n!=0)return n;}
  return 0;
 }
 static void download(Context ctx,String url,String sha,File target,long maximum,AtomicBoolean cancel,Progress progress)throws Exception{
  requireNetwork(ctx);target.getParentFile().mkdirs();File part=new File(target.getPath()+".part");part.delete();
  HttpURLConnection conn=connection(url);
  try{
   long declared=-1;String content=conn.getHeaderField("Content-Length");if(content!=null)try{declared=Long.parseLong(content);}catch(NumberFormatException ignored){}
   if(declared>maximum)throw new IOException("Téléchargement trop volumineux");
   if(declared>0&&target.getParentFile().getUsableSpace()<declared+128L*1024*1024)throw new IOException("Espace libre insuffisant pour la mise à jour");
   try(InputStream in=new BufferedInputStream(conn.getInputStream());OutputStream out=new BufferedOutputStream(new FileOutputStream(part))){
    byte[] buf=new byte[65536];long received=0;int n,old=-2;
    while((n=in.read(buf))!=-1){
     MediaPipeline.guard(cancel);received+=n;if(received>maximum)throw new IOException("Limite de téléchargement dépassée");
     out.write(buf,0,n);int pct=declared>0?(int)(received*100/declared):-1;if(pct!=old){progress.update(pct);old=pct;}
    }
    if(declared>=0&&received!=declared)throw new IOException("Téléchargement incomplet");
   }
   if(!ModelStore.sha(part).equalsIgnoreCase(sha))throw new IOException("SHA-256 incorrect");
   target.delete();if(!part.renameTo(target))throw new IOException("Impossible de finaliser le fichier");
  }finally{conn.disconnect();part.delete();}
 }
 static File apk(Context c,Release release,AtomicBoolean cancel,Progress progress)throws Exception{
  File f=new File(c.getCacheDir(),"updates/sync30-"+release.code+".apk");
  // Complete offline APK includes neural weights and can approach the release asset limit.
  download(c,release.apk,release.sha,f,2_000_000_000L,cancel,progress);
  try{verifyApk(c,f,release.code);return f;}catch(Exception e){f.delete();throw e;}
 }
 @SuppressWarnings("deprecation")
 static void verifyApk(Context c,File apk,int expected)throws Exception{
  PackageManager pm=c.getPackageManager();
  PackageInfo local=pm.getPackageInfo(c.getPackageName(),PackageManager.GET_SIGNATURES);
  PackageInfo remote=pm.getPackageArchiveInfo(apk.getAbsolutePath(),PackageManager.GET_SIGNATURES);
  if(remote==null||!c.getPackageName().equals(remote.packageName)||remote.versionCode!=expected||remote.versionCode<=local.versionCode)throw new IOException("Package ou version APK incorrect");
  if(local.signatures==null||remote.signatures==null||!new HashSet<>(Arrays.asList(local.signatures)).equals(new HashSet<>(Arrays.asList(remote.signatures))))throw new IOException("Signature incompatible : installation bloquée pour protéger les données");
 }
 static Intent installer(Context c,File apk){
  Uri uri=FileProvider.getUriForFile(c,c.getPackageName()+".files",apk);
  return new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
 }
}
