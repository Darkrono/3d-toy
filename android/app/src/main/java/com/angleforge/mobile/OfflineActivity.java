package com.angleforge.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class OfflineActivity extends Activity {
    private static final int BG=0xff0c1720,PANEL=0xff172b36,MINT=0xff80e1c4,TEXT=0xffeff6f5,MUTED=0xff9fb5bc;
    private static final String ORIGIN="https://angleforge-offline.invalid/";
    private static final int IMPORT=701,EXPORT=702;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private volatile File current;
    private String exporting="";
    private boolean busy=false;
    private volatile boolean closed=false;
    private TextView title,status;
    private WebView viewer;
    private Button open,library,save,share,remove;
    private LinearLayout empty,preview;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null)exporting=state.getString("exporting","");
        build();
        String last=getSharedPreferences("offline",MODE_PRIVATE).getString("last","");
        try{show(OfflineModels.resolve(this,last));}catch(Exception e){empty();}
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putString("exporting",exporting);}
    @Override protected void onPause(){super.onPause();if(viewer!=null)viewer.onPause();}
    @Override protected void onResume(){super.onResume();if(viewer!=null)viewer.onResume();}
    @Override protected void onDestroy(){closed=true;io.shutdownNow();if(viewer!=null){viewer.stopLoading();viewer.destroy();viewer=null;}super.onDestroy();}
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable bg(int c,int r){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(r));return d;}
    private LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView text(String t,int sz,int color,boolean bold){TextView v=new TextView(this);v.setText(t);v.setTextSize(sz);v.setTextColor(color);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;}
    private Button button(String t,boolean primary){Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setTextSize(14);b.setTextColor(primary?BG:TEXT);b.setBackground(bg(primary?MINT:PANEL,12));b.setMinHeight(dp(48));return b;}
    private void gap(LinearLayout l,int h){l.addView(new View(this),new LinearLayout.LayoutParams(1,dp(h)));}
    private void even(LinearLayout r,View v,boolean margin){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);if(margin)lp.leftMargin=dp(8);r.addView(v,lp);}
    private void build(){
        LinearLayout root=col();root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets a=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(dp(16)+a.left,dp(12)+a.top,dp(16)+a.right,dp(12)+a.bottom);}
            else v.setPadding(dp(16),dp(12)+insets.getSystemWindowInsetTop(),dp(16),dp(12)+insets.getSystemWindowInsetBottom());return insets;
        });
        LinearLayout header=row();Button back=button("‹ Studio",false);back.setContentDescription("Back to studio");back.setOnClickListener(v->finish());header.addView(back,new LinearLayout.LayoutParams(dp(92),dp(44)));
        TextView tag=text("OFFLINE VIEWER",12,MINT,true);tag.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);header.addView(tag,new LinearLayout.LayoutParams(0,-2,1));root.addView(header);
        gap(root,14);title=text("Your 3D models",25,TEXT,true);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);root.addView(title);
        status=text("Open a downloaded GLB. No server needed.",13,MUTED,false);root.addView(status);gap(root,12);
        LinearLayout top=row();open=button("Import GLB",true);open.setOnClickListener(v->pick());library=button("My models",false);library.setOnClickListener(v->list());even(top,open,false);even(top,library,true);root.addView(top);gap(root,12);
        FrameLayout stage=new FrameLayout(this);stage.setBackground(bg(PANEL,14));root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        preview=col();stage.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        viewer=new WebView(this);viewer.setBackgroundColor(PANEL);
        WebSettings ws=viewer.getSettings();ws.setJavaScriptEnabled(true);ws.setAllowFileAccess(false);ws.setAllowContentAccess(false);ws.setDomStorageEnabled(false);ws.setCacheMode(WebSettings.LOAD_NO_CACHE);ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);ws.setJavaScriptCanOpenWindowsAutomatically(false);
        viewer.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                Uri u=r.getUrl();
                if(!"GET".equals(r.getMethod())||!"https".equals(u.getScheme())||!"angleforge-offline.invalid".equals(u.getHost())||u.getPort()!=-1||u.getQuery()!=null||u.getFragment()!=null)return blocked();
                try{
                    String p=u.getPath();
                    if("/index.html".equals(p))return response("text/html","UTF-8",getAssets().open("offline/index.html"));
                    if("/viewer.js".equals(p))return response("application/javascript","UTF-8",getAssets().open("offline/viewer.js"));
                    if("/model.glb".equals(p)){File f=current;if(f!=null)return response(OfflineModels.MIME,null,new FileInputStream(f));}
                }catch(IOException ignored){}
                return blocked();
            }
        });
        preview.addView(viewer,new LinearLayout.LayoutParams(-1,0,1));
        empty=col();empty.setGravity(Gravity.CENTER);empty.setPadding(dp(22),dp(22),dp(22),dp(22));TextView icon=text("◇",56,MINT,false);empty.addView(icon);
        TextView prompt=text("Open a 3D model",21,TEXT,true);prompt.setGravity(Gravity.CENTER);empty.addView(prompt);gap(empty,8);
        TextView description=text("Download a GLB from the AngleForge Colab notebook, then import it here to rotate and inspect it.",14,MUTED,false);description.setGravity(Gravity.CENTER);empty.addView(description);
        stage.addView(empty,new FrameLayout.LayoutParams(-1,-1));
        gap(root,12);LinearLayout actions=row();save=button("Save copy",false);save.setOnClickListener(v->export());share=button("Share GLB",true);share.setOnClickListener(v->share());even(actions,save,false);even(actions,share,true);root.addView(actions);gap(root,7);
        remove=button("Remove from device",false);remove.setOnClickListener(v->delete());root.addView(remove,new LinearLayout.LayoutParams(-1,dp(44)));
        setContentView(root);
    }
    private WebResourceResponse response(String mime,String encoding,InputStream stream){Map<String,String> headers=new HashMap<>();headers.put("Cache-Control","no-store");headers.put("X-Content-Type-Options","nosniff");return new WebResourceResponse(mime,encoding,200,"OK",headers,stream);}
    private WebResourceResponse blocked(){return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
    private void controls(){open.setEnabled(!busy);library.setEnabled(!busy);save.setEnabled(!busy&&current!=null);share.setEnabled(!busy&&current!=null);remove.setEnabled(!busy&&current!=null);}
    private void empty(){current=null;getSharedPreferences("offline",MODE_PRIVATE).edit().remove("last").apply();viewer.stopLoading();viewer.loadUrl("about:blank");preview.setVisibility(View.GONE);empty.setVisibility(View.VISIBLE);title.setText("Your 3D models");status.setText("Open a downloaded GLB. No server needed.");controls();}
    private void show(File f){viewer.stopLoading();current=f;getSharedPreferences("offline",MODE_PRIVATE).edit().putString("last",f.getName()).apply();title.setText(OfflineModels.label(f));status.setText(OfflineModels.size(f)+" · Stored privately on this device");empty.setVisibility(View.GONE);preview.setVisibility(View.VISIBLE);viewer.loadUrl(ORIGIN+"index.html");controls();}
    private void pick(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivityForResult(i,IMPORT);}
    private void list(){try{
        File[] files=OfflineModels.directory(this).listFiles((dir,name)->name.endsWith(".glb"));if(files==null||files.length==0){toast("No imported models yet.");return;}
        Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());String[] names=new String[files.length];for(int n=0;n<files.length;n++)names[n]=OfflineModels.label(files[n])+" · "+OfflineModels.size(files[n]);
        new AlertDialog.Builder(this).setTitle("My offline models").setItems(names,(d,i)->show(files[i])).setNegativeButton("Close",null).show();
    }catch(Exception e){toast("Unable to open model library.");}}
    private void export(){File f=current;if(f==null)return;exporting=f.getName();Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(OfflineModels.MIME).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,OfflineModels.label(f));startActivityForResult(i,EXPORT);}
    private void share(){File f=current;if(f==null)return;Uri uri=new Uri.Builder().scheme("content").authority(getPackageName()+".models").appendPath(f.getName()).build();Intent i=new Intent(Intent.ACTION_SEND).setType(OfflineModels.MIME).putExtra(Intent.EXTRA_STREAM,uri);i.setClipData(ClipData.newRawUri("GLB model",uri));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(Intent.createChooser(i,"Share model"));}
    private void delete(){File f=current;if(f==null)return;new AlertDialog.Builder(this).setTitle("Remove imported model?").setMessage("Only this private offline copy will be deleted. The original download remains.").setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,w)->{if(f.delete())empty();else toast("Could not remove model.");}).show();}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null||data.getData()==null)return;Uri uri=data.getData();
        if(request==IMPORT){busy=true;controls();status.setText("Importing and checking GLB…");io.execute(()->{
            try{File f=OfflineModels.importDocument(this,uri);ui(()->{busy=false;show(f);});}
            catch(Exception e){ui(()->{busy=false;controls();status.setText(current==null?"Open a downloaded GLB. No server needed.":OfflineModels.size(current)+" · Stored privately on this device");toast("Import failed: "+message(e));});}
        });}else if(request==EXPORT){String name=exporting;busy=true;controls();io.execute(()->{
            try{OfflineModels.export(this,OfflineModels.resolve(this,name),uri);ui(()->{busy=false;controls();toast("GLB copy saved.");});}
            catch(Exception e){ui(()->{busy=false;controls();toast("Save failed: "+message(e));});}
        });}
    }
    private void ui(Runnable r){if(!closed)runOnUiThread(()->{if(!closed)r.run();});}
    private String message(Exception e){return e.getMessage()==null?"Unexpected error":e.getMessage();}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
}
