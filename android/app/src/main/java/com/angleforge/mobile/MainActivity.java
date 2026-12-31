package com.angleforge.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int BG = 0xff0c1720, PANEL = 0xff172b36, MINT = 0xff80e1c4,
            TEXT = 0xffeff6f5, MUTED = 0xff9fb5bc;
    private static final String[] KEYS = {"front", "left", "back", "right"};
    private static final String[] LABELS = {"Front", "Left", "Back", "Right"};
    private static final int PICK = 100, CAMERA = 200, EXPORT = 300;
    private final Uri[] photos = new Uri[4];
    private final ImageView[] images = new ImageView[4];
    private final TextView[] hints = new TextView[4];
    private final ExecutorService network = Executors.newCachedThreadPool();
    private SharedPreferences prefs;
    private TextView status, connection, selectedCount;
    private ProgressBar progress;
    private Button generate, download;
    private WebView viewer;
    private CheckBox texture;
    private volatile String activeJob = "", downloadJob = "";
    private volatile boolean busy = false, closed = false;
    private Uri cameraUri;
    private int cameraSlot = -1;
    private volatile int pollEpoch = 0;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("angleforge", MODE_PRIVATE);
        if (state != null) {
            for(int i=0;i<4;i++) {
                String p=state.getString("photo"+i);
                if(p!=null) photos[i]=Uri.parse(p);
            }
            String c=state.getString("cameraUri"); if(c!=null) cameraUri=Uri.parse(c);
            cameraSlot=state.getInt("cameraSlot",-1);
            downloadJob=state.getString("downloadJob","");
        }
        buildUi();
        refreshConnection();
        refreshCount();
        String old = prefs.getString("lastJob", "");
        if (old != null && !old.isEmpty() && readyConfig()) follow(old);
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        for(int i=0;i<4;i++) if(photos[i]!=null) b.putString("photo"+i, photos[i].toString());
        if(cameraUri!=null) b.putString("cameraUri",cameraUri.toString());
        b.putInt("cameraSlot",cameraSlot);
        b.putString("downloadJob",downloadJob);
    }

    @Override protected void onDestroy() {
        closed=true; pollEpoch++; network.shutdownNow();
        if(viewer!=null) viewer.destroy();
        super.onDestroy();
    }

    private int dp(float n){return (int)(getResources().getDisplayMetrics().density*n+0.5f);}
    private GradientDrawable bg(int color, int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView txt(String s, int size, int color, boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;
    }
    private LinearLayout col(){
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;
    }
    private LinearLayout row(){
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    private void gap(LinearLayout l,int h){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(h)));}
    private Button btn(String label, boolean primary){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextSize(15);
        b.setTextColor(primary?BG:TEXT);b.setBackground(bg(primary?MINT:PANEL,12));
        b.setMinHeight(dp(46));b.setPadding(dp(12),dp(8),dp(12),dp(8));return b;
    }
    private void full(LinearLayout l,View v,int height){l.addView(v,new LinearLayout.LayoutParams(-1,height<0?height:dp(height)));}

    private void buildUi(){
        LinearLayout root=col();root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets a=insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(dp(18)+a.left,dp(12)+a.top,dp(18)+a.right,dp(10)+a.bottom);
            }else v.setPadding(dp(18),dp(12)+insets.getSystemWindowInsetTop(),dp(18),dp(10)+insets.getSystemWindowInsetBottom());
            return insets;
        });
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout body=col();scroll.addView(body);
        LinearLayout top=row();LinearLayout title=col();
        title.addView(txt("ANGLEFORGE",13,MINT,true));
        title.addView(txt("3D Studio",32,TEXT,true));
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button settings=btn("Server",false);settings.setOnClickListener(v->settings());
        top.addView(settings,new LinearLayout.LayoutParams(dp(92),dp(42)));
        full(body,top,-2);
        connection=txt("Not connected",13,MUTED,false);full(body,connection,-2);
        gap(body,16);
        Button offline=btn("Open GLB · Offline viewer",true);
        offline.setOnClickListener(v->startActivity(new Intent(this,OfflineActivity.class)));
        full(body,offline,52);
        full(body,txt("Open a GLB from free Colab or your phone. No GPU server required.",13,MUTED,false),-2);
        gap(body,24);
        full(body,txt("New reconstruction",22,TEXT,true),-2);
        full(body,txt("Add photos of the same subject from different sides.",14,MUTED,false),-2);
        gap(body,14);
        for(int r=0;r<2;r++){
            LinearLayout line=row();
            for(int c=0;c<2;c++){
                final int i=r*2+c;
                LinearLayout tile=col();tile.setPadding(dp(10),dp(10),dp(10),dp(10));tile.setBackground(bg(PANEL,16));
                tile.addView(txt(LABELS[i],16,TEXT,true));
                ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setBackground(bg(BG,12));
                images[i]=image;tile.addView(image,new LinearLayout.LayoutParams(-1,dp(114)));
                image.setContentDescription(LABELS[i]+" photo");image.setOnClickListener(v->choose(i));
                hints[i]=txt("Tap to add",12,MUTED,false);tile.addView(hints[i]);
                Button choose=btn("Choose photo",false);choose.setTextColor(MINT);choose.setTextSize(13);
                choose.setOnClickListener(v->choose(i));tile.addView(choose,new LinearLayout.LayoutParams(-1,dp(40)));
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
                if(c==0)p.rightMargin=dp(10);line.addView(tile,p);
                showPhoto(i);
            }
            full(body,line,-2);gap(body,10);
        }
        selectedCount=txt("",13,MUTED,false);full(body,selectedCount,-2);
        texture=new CheckBox(this);texture.setText("Generate realistic textures");texture.setTextColor(TEXT);texture.setChecked(true);full(body,texture,-2);
        gap(body,6);
        generate=btn("Generate 3D model",true);generate.setOnClickListener(v->submit());full(body,generate,52);
        gap(body,20);
        full(body,txt("Your model",22,TEXT,true),-2);
        status=txt("No active reconstruction",14,MUTED,false);full(body,status,-2);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);full(body,progress,8);
        gap(body,10);
        viewer=new WebView(this);
        viewer.setBackgroundColor(PANEL);
        viewer.getSettings().setJavaScriptEnabled(true);
        viewer.getSettings().setAllowFileAccess(false);
        viewer.getSettings().setAllowContentAccess(false);
        viewer.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,android.webkit.WebResourceRequest request){
                return !sameOrigin(request.getUrl().toString());
            }
        });
        viewer.loadData("<html><body style='background:#172b36;color:#9fb5bc;font:16px sans-serif;height:95vh;display:grid;place-items:center;margin:0'>Model preview appears here</body></html>","text/html","UTF-8");
        full(body,viewer,360);
        gap(body,10);
        LinearLayout actions=row();
        download=btn("Save GLB",true);download.setEnabled(false);download.setOnClickListener(v->exportModel());
        Button library=btn("My models",false);library.setOnClickListener(v->history());
        actions.addView(download,new LinearLayout.LayoutParams(0,dp(48),1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);lp.leftMargin=dp(10);
        actions.addView(library,lp);full(body,actions,-2);gap(body,18);
        setContentView(root);
    }

    private void choose(int i){
        new AlertDialog.Builder(this).setTitle(LABELS[i]+" photo").setItems(new String[]{"Select from gallery","Take a photo","Remove photo"},(d,w)->{
            if(w==0){
                Intent in=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
                in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(in,PICK+i);
            } else if(w==1) takePhoto(i);
            else {photos[i]=null;showPhoto(i);refreshCount();}
        }).show();
    }
    private void takePhoto(int i){
        if(Build.VERSION.SDK_INT<29){toast("For older Android versions, use the camera app and select the saved photo.");return;}
        try{
            ContentValues cv=new ContentValues();cv.put(MediaStore.Images.Media.DISPLAY_NAME,"AngleForge-"+System.currentTimeMillis()+".jpg");
            cv.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");cv.put(MediaStore.Images.Media.IS_PENDING,1);
            cameraUri=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,cv);
            if(cameraUri==null)throw new Exception("Camera storage unavailable");
            cameraSlot=i;
            Intent in=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            in.putExtra(MediaStore.EXTRA_OUTPUT,cameraUri);in.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(in,CAMERA+i);
        }catch(Exception e){if(cameraUri!=null)getContentResolver().delete(cameraUri,null,null);cameraUri=null;toast("Camera unavailable. Select an existing photo.");}
    }

    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code>=PICK&&code<PICK+4&&result==RESULT_OK&&data!=null){
            Uri u=data.getData();if(u==null)return;
            try{getContentResolver().takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
            int i=code-PICK;photos[i]=u;showPhoto(i);refreshCount();
        }else if(code>=CAMERA&&code<CAMERA+4){
            if(cameraUri!=null){
                if(result==RESULT_OK){
                    ContentValues cv=new ContentValues();cv.put(MediaStore.Images.Media.IS_PENDING,0);
                    getContentResolver().update(cameraUri,cv,null,null);
                    int i=code-CAMERA;photos[i]=cameraUri;showPhoto(i);refreshCount();
                }else getContentResolver().delete(cameraUri,null,null);
            }cameraUri=null;cameraSlot=-1;
        }else if(code==EXPORT&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            Uri destination=data.getData();String job=downloadJob;
            network.execute(()->saveGlb(job,destination));
        }
    }
    private void showPhoto(int i){
        if(photos[i]==null){images[i].setImageDrawable(null);hints[i].setText("Tap to add");return;}
        try{
            if(Build.VERSION.SDK_INT>=28){
                android.graphics.ImageDecoder.Source src=android.graphics.ImageDecoder.createSource(getContentResolver(),photos[i]);
                images[i].setImageBitmap(android.graphics.ImageDecoder.decodeBitmap(src,(decoder,info,source)->{
                    int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                    decoder.setTargetSampleSize(Math.max(1,Math.max(w,h)/300));
                }));
            }else images[i].setImageURI(photos[i]);
            hints[i].setText("Photo added");
        }catch(Exception e){photos[i]=null;images[i].setImageDrawable(null);hints[i].setText("Unable to read photo");}
    }
    private void refreshCount(){if(selectedCount==null)return;int n=0;for(Uri u:photos)if(u!=null)n++;selectedCount.setText(n+" of 4 angles added · Front + one other required");}
    private String base(){return prefs.getString("server","").replaceAll("/+$","");}
    private String token(){return prefs.getString("token","");}
    private boolean readyConfig(){return base().startsWith("https://")&&!token().isEmpty();}
    private boolean sameOrigin(String address){
        try{URL a=new URL(address),b=new URL(base());return a.getProtocol().equals(b.getProtocol())&&a.getHost().equalsIgnoreCase(b.getHost())&&a.getPort()==b.getPort();}
        catch(Exception e){return false;}
    }
    private void refreshConnection(){connection.setText(readyConfig()?"Private GPU server configured":"Configure your private GPU server");}
    private void settings(){
        if(busy){toast("Wait until the current job finishes before changing servers.");return;}
        LinearLayout box=col();box.setPadding(dp(20),dp(10),dp(20),dp(8));
        EditText server=new EditText(this);server.setHint("https://your-gpu-server.example");server.setText(base());server.setSingleLine(true);server.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        EditText secret=new EditText(this);secret.setHint("Server access token");secret.setText(token());secret.setSingleLine(true);secret.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(txt("GPU server HTTPS URL",14,TEXT,true));box.addView(server);
        box.addView(txt("Access token",14,TEXT,true));box.addView(secret);
        AlertDialog dlg=new AlertDialog.Builder(this).setTitle("Private server").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Connect",null).create();
        dlg.setOnShowListener(d->dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String u=server.getText().toString().trim().replaceAll("/+$",""),t=secret.getText().toString().trim();
            try{
                URL parsed=new URL(u);
                if(!"https".equals(parsed.getProtocol())||parsed.getHost().isEmpty()||parsed.getUserInfo()!=null||parsed.getQuery()!=null||parsed.getRef()!=null||t.length()<32)throw new Exception();
            }catch(Exception e){toast("Enter an HTTPS server URL and access token (32+ characters).");return;}
            if(!base().equals(u)){prefs.edit().remove("lastJob").apply();activeJob="";download.setEnabled(false);}
            prefs.edit().putString("server",u).putString("token",t).apply();
            refreshConnection();dlg.dismiss();
            network.execute(()->{try{JSONObject j=jsonRequest("GET","/health");ui(()->connection.setText(j.optBoolean("viewer_available")?"GPU API connected":"API connected · 3D viewer missing"));}
                catch(Exception e){ui(()->connection.setText("Connection failed — check server settings"));}});
        }));dlg.show();
    }
    private void submit(){
        if(busy)return;if(!readyConfig()){settings();return;}
        int n=0;for(Uri u:photos)if(u!=null)n++;
        if(photos[0]==null||n<2){toast("Add the front view and at least one more angle.");return;}
        boolean textured=texture.isChecked();Uri[] copy=photos.clone();
        new AlertDialog.Builder(this).setTitle("Generate model?").setMessage("Your selected photos will be sent to your configured GPU server. Cloud GPU usage may incur compute charges.").setNegativeButton("Cancel",null).setPositiveButton("Generate",(d,w)->{
            busy=true;generate.setEnabled(false);download.setEnabled(false);progress.setProgress(0);status.setText("Uploading reference photos…");
            network.execute(()->{
                try{
                    String boundary="AngleForge"+System.nanoTime();
                    HttpURLConnection c=open("POST","/jobs");c.setDoOutput(true);c.setChunkedStreamingMode(65536);c.setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);
                    try(OutputStream out=c.getOutputStream()){
                        write(out,"--"+boundary+"\r\nContent-Disposition: form-data; name=\"textured\"\r\n\r\n"+textured+"\r\n");
                        for(int i=0;i<4;i++)if(copy[i]!=null){
                            write(out,"--"+boundary+"\r\nContent-Disposition: form-data; name=\""+KEYS[i]+"\"; filename=\""+KEYS[i]+".jpg\"\r\nContent-Type: application/octet-stream\r\n\r\n");
                            try(InputStream in=getContentResolver().openInputStream(copy[i])){if(in==null)throw new Exception("Could not read a photo");transfer(in,out);}
                            write(out,"\r\n");
                        }write(out,"--"+boundary+"--\r\n");
                    }
                    JSONObject result=new JSONObject(response(c));String id=result.getString("id");
                    prefs.edit().putString("lastJob",id).apply();
                    ui(()->follow(id));
                }catch(Exception e){ui(()->finishError("Upload failed: "+message(e)));}
            });
        }).show();
    }
    private void follow(String id){
        activeJob=id;busy=true;generate.setEnabled(false);download.setEnabled(false);status.setText("Loading model status…");
        int epoch=++pollEpoch;
        network.execute(()->{
            int retries=0;
            while(!closed&&epoch==pollEpoch){
                try{
                    JSONObject job=jsonRequest("GET","/jobs/"+id);retries=0;
                    String state=job.getString("status"),msg=job.optString("message"),path=job.optString("viewer_path");
                    int value=job.optInt("progress");
                    ui(()->{if(epoch!=pollEpoch)return;status.setText(msg+(state.equals("running")?" · "+value+"%":""));progress.setProgress(value);});
                    if(state.equals("succeeded")){
                        ui(()->{if(epoch!=pollEpoch)return;busy=false;generate.setEnabled(true);download.setEnabled(true);progress.setProgress(100);if(!path.isEmpty()&&path.startsWith("/view/"))viewer.loadUrl(base()+path);});return;
                    }
                    if(state.equals("failed")){ui(()->finishError(msg));return;}
                    Thread.sleep(2500);
                }catch(InterruptedException e){return;}
                catch(Exception e){
                    if(++retries>=4){ui(()->finishError("Could not reach server. Open My models to resume."));return;}
                    try{Thread.sleep(3500);}catch(InterruptedException stop){return;}
                }
            }
        });
    }
    private void history(){
        if(!readyConfig()){settings();return;}
        network.execute(()->{
            try{
                JSONArray jobs=jsonRequest("GET","/jobs").getJSONArray("jobs");String[] names=new String[jobs.length()],ids=new String[jobs.length()];
                for(int i=0;i<jobs.length();i++){JSONObject j=jobs.getJSONObject(i);ids[i]=j.getString("id");names[i]="Model "+ids[i].substring(0,8)+"  ·  "+j.getString("status");}
                ui(()->{if(names.length==0){toast("No generated models yet.");return;}new AlertDialog.Builder(this).setTitle("My models").setItems(names,(d,i)->{
                    if(busy&&!activeJob.equals(ids[i])){toast("Wait for the current model to finish.");return;}
                    prefs.edit().putString("lastJob",ids[i]).apply();follow(ids[i]);
                }).setNegativeButton("Close",null).show();});
            }catch(Exception ex){ui(()->toast("Unable to load models: "+message(ex)));}
        });
    }
    private void exportModel(){
        if(activeJob.isEmpty())return;downloadJob=activeJob;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("model/gltf-binary").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"AngleForge-"+activeJob.substring(0,8)+".glb");
        startActivityForResult(i,EXPORT);
    }
    private void saveGlb(String job,Uri dest){
        try{
            HttpURLConnection c=open("GET","/jobs/"+job+"/download");
            if(c.getResponseCode()!=200)throw new Exception("Download unavailable");
            try(InputStream in=c.getInputStream();OutputStream out=getContentResolver().openOutputStream(dest,"w")){
                if(out==null)throw new Exception("Cannot open destination");transfer(in,out);
            }finally{c.disconnect();}
            ui(()->toast("GLB model saved."));
        }catch(Exception e){ui(()->toast("Save failed: "+message(e)));}
    }
    private HttpURLConnection open(String method,String path)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(base()+path).openConnection();
        c.setRequestMethod(method);c.setConnectTimeout(20000);c.setReadTimeout(45000);
        c.setRequestProperty("Authorization","Bearer "+token());c.setInstanceFollowRedirects(false);
        return c;
    }
    private JSONObject jsonRequest(String method,String path)throws Exception{return new JSONObject(response(open(method,path)));}
    private String response(HttpURLConnection c)throws Exception{
        try{
            int code=c.getResponseCode();InputStream stream=(code>=200&&code<300)?c.getInputStream():c.getErrorStream();
            String body="";
            if(stream!=null)try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){transfer(in,out);body=out.toString("UTF-8");}
            if(code<200||code>=300){String detail="HTTP "+code;try{detail=new JSONObject(body).optString("detail",detail);}catch(Exception ignored){}throw new Exception(detail);}
            return body;
        }finally{c.disconnect();}
    }
    private void write(OutputStream out,String text)throws Exception{out.write(text.getBytes(StandardCharsets.UTF_8));}
    private void transfer(InputStream in,OutputStream out)throws Exception{byte[] b=new byte[65536];int size;while((size=in.read(b))!=-1)out.write(b,0,size);}
    private void finishError(String text){busy=false;generate.setEnabled(true);download.setEnabled(false);status.setText(text);}
    private String message(Exception e){return e.getMessage()==null?"Unexpected error":e.getMessage();}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private void ui(Runnable r){if(!closed)runOnUiThread(()->{if(!closed)r.run();});}
}
