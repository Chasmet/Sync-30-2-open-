package fr.chk.sync30open;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicBoolean;

/** Each release asset is bounded. Only changed ONNX modules require a network transfer. */
final class ModelComponents {
 private static final long MAX_PART = 256L * 1024 * 1024;
 private static final long RESERVE = 128L * 1024 * 1024;

 static void fetch(Context context, Updates.ModelRelease release, File stage, File active,
                   AtomicBoolean cancel, Updates.Progress progress) throws Exception {
  if (release.bytes <= 0 || release.bytes > ModelStore.MAX_BYTES ||
      !release.url.endsWith("/components.json")) throw new IOException("Catalogue de modèles invalide");
  File manifest = new File(stage,"manifest.json");
  Updates.download(context,release.url,release.sha,manifest,65536,cancel,p -> {});
  JSONObject index = ModelStore.manifest(stage);
  JSONObject hashes = index.getJSONObject("files"), modules = index.getJSONObject("modules");
  if (!"musetalk15".equals(index.getString("engine")) || index.getInt("schema") != 1 ||
      !release.version.equals(index.getString("version")) || release.bytes != index.getLong("bytes") ||
      hashes.length() != modules.length() || modules.length() > 30)
   throw new IOException("Manifeste de composants incompatible");
  String base = release.url.substring(0,release.url.lastIndexOf('/')+1);
  byte[] buffer = new byte[65536];
  long done = 0;
  File chunk = new File(stage,"download.chunk");
  // Discard only an unfinished chunk; completed verified modules survive retries.
  if(chunk.exists()&&!chunk.delete())throw new IOException("Impossible de nettoyer le composant temporaire");
  File partialChunk=new File(stage,"download.chunk.part");
  if(partialChunk.exists()&&!partialChunk.delete())throw new IOException("Impossible de nettoyer le téléchargement interrompu");
  for (Iterator<String> names=hashes.keys();names.hasNext();) {
   String name=names.next(), expected=hashes.getString(name);
   if (!ModelStore.allowed(name) || name.equals("manifest.json") || !expected.matches("[0-9a-f]{64}"))
    throw new IOException("Nom ou empreinte de module invalide");
   JSONArray pieces=modules.getJSONArray(name);
   if (pieces.length()==0 || pieces.length()>128) throw new IOException("Découpage de module invalide");
   long length=0;
   for (int i=0;i<pieces.length();i++) {
    JSONObject part=pieces.getJSONObject(i);
    long bytes=part.getLong("bytes");
    if (bytes<=0 || bytes>MAX_PART || !part.getString("sha256").matches("[0-9a-f]{64}"))
     throw new IOException("Composant invalide");
    length+=bytes;
   }
   if (length>release.bytes-done) throw new IOException("Taille du modèle incohérente");
   MediaPipeline.guard(cancel);
   File target=new File(stage,name), old=new File(active,name);
   if(target.isFile()&&target.length()==length&&ModelStore.sha(target).equals(expected)){
    done+=length;progress.update((int)(done*95/release.bytes));continue;
   }
   if(target.exists()&&!target.delete())throw new IOException("Impossible de nettoyer le module incomplet: "+name);
   if (old.isFile() && old.length()==length && ModelStore.sha(old).equals(expected)) {
    try {
     Os.link(old.getAbsolutePath(),target.getAbsolutePath());
    } catch (ErrnoException e) {
     if(stage.getUsableSpace()<length+RESERVE)throw new IOException("Espace insuffisant pour réutiliser "+name);
     try (InputStream in=new FileInputStream(old); OutputStream out=new FileOutputStream(target)) {
      copy(in,out,buffer,cancel);
     }
    }
    done+=length;
    progress.update((int)(done*95/release.bytes));
    continue;
   }
   if (stage.getUsableSpace()<length+Math.min(MAX_PART,length)+RESERVE)
    throw new IOException("Espace insuffisant pour le module "+name);
   try (OutputStream out=new BufferedOutputStream(new FileOutputStream(target))) {
    for (int i=0;i<pieces.length();i++) {
     JSONObject part=pieces.getJSONObject(i);
     String hash=part.getString("sha256");
     long bytes=part.getLong("bytes"), before=done;
     Updates.download(context,base+hash,hash,chunk,bytes,cancel,
       p -> progress.update((int)((before+bytes*Math.max(0,p)/100)*95/release.bytes)));
     if (chunk.length()!=bytes) throw new IOException("Composant incomplet");
     try (InputStream in=new FileInputStream(chunk)) { copy(in,out,buffer,cancel); }
     if (!chunk.delete()) throw new IOException("Impossible de libérer le stockage temporaire");
     done+=bytes;
    }
   }
   if(target.length()!=length||!ModelStore.sha(target).equals(expected)){
    target.delete();throw new IOException("Intégrité du module incorrecte: "+name);
   }
  }
  if (done!=release.bytes) throw new IOException("Poids incomplets");
 }

 private static void copy(InputStream in,OutputStream out,byte[] buffer,AtomicBoolean cancel) throws IOException {
  int n;
  while ((n=in.read(buffer))!=-1) {
   MediaPipeline.guard(cancel);
   out.write(buffer,0,n);
  }
 }
}
