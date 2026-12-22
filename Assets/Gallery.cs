using System;
using System.IO;
using UnityEngine;

public sealed class Gallery : MonoBehaviour {
    [Serializable] class Entry { public string id, titleEN; }
    [Serializable] class Catalog { public Entry[] items; }
    Entry[] items;
    int index;
    Texture2D photo;
    Mesh cloud;
    Material dots;
    bool expanded;
    float amount, yaw;
    string error="";
    void Start(){
        items=JsonUtility.FromJson<Catalog>(Resources.Load<TextAsset>("catalog").text).items;
        dots=new Material(Resources.Load<Shader>("PointCloud"));
        Select(Math.Max(0,Array.FindIndex(items,s=>s.id=="christmas-room")));
    }
    void Select(int i){
        index=(i+items.Length)%items.Length;
        var id=items[index].id;
        photo=Resources.Load<Texture2D>(id);
        if(cloud) Destroy(cloud);
        cloud=new Mesh{indexFormat=UnityEngine.Rendering.IndexFormat.UInt32};
        using var reader=new BinaryReader(new MemoryStream(Resources.Load<TextAsset>(id).bytes));
        int n=(int)(reader.BaseStream.Length/24);
        var v=new Vector3[n*4]; var colors=new Color32[n*4];
        var uv=new Vector2[n*4]; var indices=new int[n*6];
        int[] order={0,1,2,2,1,3};
        for(int k=0;k<n;k++){
            Vector3 p=new Vector3(reader.ReadSingle(),reader.ReadSingle(),reader.ReadSingle());
            Color32 c=new Color(reader.ReadSingle(),reader.ReadSingle(),reader.ReadSingle());
            for(int j=0;j<4;j++){
                v[k*4+j]=p; colors[k*4+j]=c;
                uv[k*4+j]=new Vector2((j%2)*2-1,(j/2)*2-1);
            }
            for(int j=0;j<6;j++) indices[k*6+j]=k*4+order[j];
        }
        cloud.vertices=v; cloud.colors32=colors; cloud.uv=uv; cloud.triangles=indices;
        cloud.bounds=new Bounds(Vector3.zero,Vector3.one*8);
        expanded=false; amount=yaw=0; error="";
    }
    void Update(){
        if(!cloud) return;
        if(Input.GetKeyDown(KeyCode.RightArrow)) Select(index+1);
        if(Input.GetKeyDown(KeyCode.LeftArrow)) Select(index-1);
        if(Input.GetKeyDown(KeyCode.Space)) expanded=!expanded;
        amount=Mathf.MoveTowards(amount,expanded?1:0,Time.deltaTime*1.35f);
        if(amount<=0) return;
        if(Input.GetMouseButton(0)) yaw=Mathf.Clamp((Input.mousePosition.x/Screen.width-.5f)*65,-28,28);
        dots.SetFloat("_Amount",amount);
        var camera=Camera.main;
        float s=Mathf.Min(camera.aspect*.85f,.65f*photo.width/photo.height)*3.46f;
        Graphics.DrawMesh(cloud,Matrix4x4.TRS(new Vector3(0,0,3),Quaternion.Euler(0,yaw*amount,0),Vector3.one*s),dots,0);
    }
    void Open(){
#if UNITY_ANDROID && !UNITY_EDITOR
        try{
            using var player=new AndroidJavaClass("com.unity3d.player.UnityPlayer");
            using var activity=player.GetStatic<AndroidJavaObject>("currentActivity");
            using var intent=new AndroidJavaObject("android.content.Intent");
            using var dest=intent.Call<AndroidJavaObject>("setClassName",Application.identifier,"com.xibihe.pinchdrop.pico.platform.LaunchActivity");
            using var data=intent.Call<AndroidJavaObject>("putExtra","gallery_scene",items[index].id);
            activity.Call("startActivity",intent);
        }catch(Exception ex){error=ex.Message; Debug.LogException(ex);}
#else
        expanded=true; error="PICO MR requires the Android build. Drag to orbit.";
#endif
    }
    void OnGUI(){
        if(!photo) return;
        float w=Screen.width,h=Screen.height;
        var label=new GUIStyle(GUI.skin.label){alignment=TextAnchor.MiddleCenter,fontSize=(int)(h*.038f)};
        var button=new GUIStyle(GUI.skin.button){fontSize=(int)Mathf.Min(h*.034f,w*.021f)};
        GUI.Label(new Rect(0,0,w,.12f*h),$"PINCHDROP    /    {index+1:00}   {items[index].titleEN}",label);
        if(amount==0) GUI.DrawTexture(new Rect(.075f*w,.17f*h,.85f*w,.66f*h),photo,ScaleMode.ScaleToFit);
        if(GUI.Button(new Rect(.025f*w,.41f*h,.09f*w,.16f*h),"<",button)) Select(index-1);
        if(GUI.Button(new Rect(.885f*w,.41f*h,.09f*w,.16f*h),">",button)) Select(index+1);
        if(GUI.Button(new Rect(.14f*w,.865f*h,.34f*w,.105f*h),expanded?"Photo":"3D preview",button)) expanded=!expanded;
        if(GUI.Button(new Rect(.52f*w,.865f*h,.34f*w,.105f*h),"Open in PICO MR",button)) Open();
        if(error.Length>0) GUI.Label(new Rect(0,.12f*h,w,.08f*h),error,button);
    }
    void OnDestroy(){if(cloud) Destroy(cloud); if(dots) Destroy(dots);}
}
