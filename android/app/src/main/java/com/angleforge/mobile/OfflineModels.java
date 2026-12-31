package com.angleforge.mobile;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Private storage for immutable imported GLB copies. No server connections. */
final class OfflineModels {
    static final long MAX_BYTES=64L*1024*1024;
    static final String MIME="model/gltf-binary";
    private static final String NAME_PATTERN="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}--[A-Za-z0-9._ -]{1,90}\\.glb";
    static File directory(Context c) throws IOException {
        File d=new File(c.getFilesDir(),"offline-models");
        if(!d.isDirectory()&&!d.mkdirs())throw new IOException("Private model folder unavailable");
        return d;
    }
    static File resolve(Context c,String name) throws IOException {
        if(name==null||!name.matches(NAME_PATTERN))throw new IOException("Invalid model ID");
        File d=directory(c), f=new File(d,name);
        if(!f.getCanonicalFile().getParentFile().equals(d.getCanonicalFile())||!f.isFile())throw new IOException("Model no longer exists");
        return f;
    }
    static String label(File f){return f.getName().substring(38);}
    static String size(File f){return String.format(java.util.Locale.US,"%.1f MB",f.length()/1000000.0);}
    static File importDocument(Context c,Uri uri) throws Exception {
        String name="Model.glb";
        try(Cursor cursor=c.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){
                if(!cursor.isNull(0))name=cursor.getString(0);
                if(!cursor.isNull(1)&&cursor.getLong(1)>MAX_BYTES)throw new IOException("Model exceeds 64 MiB");
            }
        }catch(SecurityException|IllegalArgumentException ignored){}
        name=name.replaceAll("(?i)\\.glb$","").replaceAll("[^A-Za-z0-9._ -]","_").trim();
        if(name.isEmpty()||name.equals(".")||name.equals(".."))name="Model";
        if(name.length()>90)name=name.substring(0,90);
        File dir=directory(c),dest=new File(dir,UUID.randomUUID()+"--"+name+".glb"),tmp=File.createTempFile("import-",".part",dir);
        try{
            try(InputStream in=c.getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(tmp)){
                if(in==null)throw new IOException("Unable to read selected file");
                byte[] b=new byte[65536];long size=0;int n;
                while((n=in.read(b))!=-1){if(Thread.currentThread().isInterrupted())throw new IOException("Import cancelled");size+=n;if(size>MAX_BYTES)throw new IOException("Model exceeds 64 MiB");out.write(b,0,n);}
            }
            validate(tmp);
            if(!tmp.renameTo(dest))throw new IOException("Unable to store model");
            return dest;
        }finally{if(tmp.exists())tmp.delete();}
    }
    private static long u32(RandomAccessFile r)throws IOException{return Integer.toUnsignedLong(Integer.reverseBytes(r.readInt()));}
    static void validate(File f)throws Exception {
        try(RandomAccessFile r=new RandomAccessFile(f,"r")){
            long total=r.length();
            if(total<28||total>MAX_BYTES||u32(r)!=0x46546c67L||u32(r)!=2||u32(r)!=total)throw new IOException("Not a complete glTF 2.0 GLB file");
            long jsonLen=u32(r);if(u32(r)!=0x4e4f534aL||jsonLen<2||jsonLen%4!=0||jsonLen>4*1024*1024||20+jsonLen+8>total)throw new IOException("Invalid GLB JSON chunk");
            byte[] json=new byte[(int)jsonLen];r.readFully(json);JSONObject j=new JSONObject(new String(json,StandardCharsets.UTF_8));
            long binLen=u32(r);if(u32(r)!=0x004e4942L||binLen%4!=0||r.getFilePointer()+binLen!=total)throw new IOException("Incomplete GLB binary data");
            if(!"2.0".equals(j.getJSONObject("asset").optString("version"))||j.getJSONArray("buffers").length()!=1)throw new IOException("Only self-contained glTF 2.0 models are supported");
            JSONObject buffer=j.getJSONArray("buffers").getJSONObject(0);long expected=buffer.getLong("byteLength");
            if(buffer.has("uri")||expected<0||expected>binLen||binLen-expected>3)throw new IOException("External or invalid GLB buffer");
            org.json.JSONArray images=j.optJSONArray("images");
            if(images!=null)for(int i=0;i<images.length();i++){JSONObject im=images.getJSONObject(i);if(im.has("uri")||!im.has("bufferView"))throw new IOException("External image resources are not supported");}
        }
    }
    static void export(Context c,File f,Uri dest)throws IOException {
        try(InputStream in=new FileInputStream(f);OutputStream out=c.getContentResolver().openOutputStream(dest,"w")){
            if(out==null)throw new IOException("Cannot open destination");
            byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){if(Thread.currentThread().isInterrupted())throw new IOException("Export cancelled");out.write(b,0,n);}
        }
    }
}
