package myicsee.app.camera;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.security.KeyStore;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Separate device-local encrypted camera records. Never included in portable backup. */
final class CameraVault {
    private static final String ALIAS="myicsee_camera_profiles_aes_v1";
    private final SharedPreferences prefs;
    CameraVault(Context context){prefs=context.getSharedPreferences("camera_profiles_v1",Context.MODE_PRIVATE);}
    private static synchronized SecretKey key(boolean create)throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(!ks.containsAlias(ALIAS)){
            if(!create)return null;
            KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());gen.generateKey();
        }
        return (SecretKey)ks.getKey(ALIAS,null);
    }
    private static byte[] aad(String id){return ("myicsee-camera-v1:"+id).getBytes(java.nio.charset.StandardCharsets.US_ASCII);}
    synchronized boolean save(CameraProfile p){
        if(p==null||(!prefs.contains(p.id)&&prefs.getAll().size()>=CameraProfile.LIMIT))return false;
        byte[] plain=null;
        try{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            DataOutputStream out=new DataOutputStream(bytes);
            out.writeUTF(p.name);out.writeUTF(p.endpoint);out.writeUTF(p.user);out.writeUTF(p.password);out.flush();
            out.writeUTF(p.deviceService);out.writeUTF(p.profileToken);out.flush();
            plain=bytes.toByteArray();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key(true));cipher.updateAAD(aad(p.id));
            String record=Base64.getEncoder().encodeToString(cipher.getIV())+"."+Base64.getEncoder().encodeToString(cipher.doFinal(plain));
            return prefs.edit().putString(p.id,record).commit();
        }catch(Exception failed){return false;}
        finally{if(plain!=null)Arrays.fill(plain,(byte)0);}
    }
    CameraProfile read(String id){
        if(!CameraProfile.idValid(id))return null;
        byte[] plain=null;
        try{
            String record=prefs.getString(id,null);
            if(record==null||record.length()>8192)return null;
            String[] parts=record.split("\\.",-1);if(parts.length!=2)return null;
            byte[] iv=Base64.getDecoder().decode(parts[0]),ct=Base64.getDecoder().decode(parts[1]);
            if(iv.length!=12||ct.length<16||ct.length>6144)return null;
            SecretKey secret=key(false);if(secret==null)return null;
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,secret,new GCMParameterSpec(128,iv));cipher.updateAAD(aad(id));
            plain=cipher.doFinal(ct);
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(plain));
            CameraProfile p=CameraProfile.of(id,in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF());
            if(p==null)return null;
            if(in.available()==0)return p; // original four-field records
            String device=in.readUTF(),token=in.readUTF();
            if(in.read()!=-1)return null;
            if(device.isEmpty()&&token.isEmpty())return p;
            return p.withOnvif(device,token);
        }catch(Exception failed){return null;}
        finally{if(plain!=null)Arrays.fill(plain,(byte)0);}
    }
    List<String> ids(){
        List<String> ids=new ArrayList<>();
        for(String id:prefs.getAll().keySet())if(CameraProfile.idValid(id))ids.add(id);
        Collections.sort(ids);
        return ids.subList(0,Math.min(ids.size(),CameraProfile.LIMIT));
    }
    boolean delete(String id){return CameraProfile.idValid(id)&&prefs.edit().remove(id).commit();}
}
