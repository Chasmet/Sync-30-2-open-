package fr.chk.sync30open;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;
import android.os.StatFs;
import java.util.Arrays;
import java.util.Locale;

final class DeviceProfile {
 private DeviceProfile(){}
 static String describe(Context c){
  ActivityManager am=(ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
  ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();
  am.getMemoryInfo(mem);
  PowerManager pm=(PowerManager)c.getSystemService(Context.POWER_SERVICE);
  String soc=Build.VERSION.SDK_INT>=31?Build.SOC_MANUFACTURER+" "+Build.SOC_MODEL:Build.HARDWARE;
  boolean arm64=Arrays.asList(Build.SUPPORTED_64_BIT_ABIS).contains("arm64-v8a");
  String thermal=Build.VERSION.SDK_INT>=29?thermalName(pm.getCurrentThermalStatus()):"Non disponible";
  long storage=new StatFs(c.getFilesDir().getAbsolutePath()).getAvailableBytes();
  return Build.MANUFACTURER+" "+Build.MODEL+"\nSoC : "+soc+
    "\nARM64 : "+(arm64?"compatible":"non détecté")+
    "\nRAM totale : "+gib(mem.totalMem)+" Gio — disponible : "+gib(mem.availMem)+" Gio"+
    "\nStockage disponible : "+gib(storage)+" Gio"+
    "\nTempérature système : "+thermal+
    "\nÉconomie système : "+(pm.isPowerSaveMode()?"active":"inactive")+
    "\nMuseTalk : CPU ONNX ; GPU/NPU non validés sur cet appareil.";
 }
 static String gib(long bytes){return String.format(Locale.FRANCE,"%.2f",bytes/1073741824.0);}
 private static String thermalName(int s){
  switch(s){
   case 0:return "Normale";
   case 1:return "Légère";
   case 2:return "Modérée";
   case 3:return "Sévère";
   case 4:return "Critique";
   case 5:return "Urgence";
   case 6:return "Arrêt imminent";
   default:return "Inconnue";
  }
 }
}
