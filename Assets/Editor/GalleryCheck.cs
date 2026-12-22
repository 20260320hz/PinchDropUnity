using System;
using System.IO;
using System.Linq;
using UnityEditor;
using UnityEditor.SceneManagement;
using UnityEngine;

public static class GalleryCheck {
    [MenuItem("PinchDrop/Check gallery")]
    public static void Run(){
        if(!EditorSceneManager.SaveCurrentModifiedScenesIfUserWantsTo()) return;
        EditorSceneManager.OpenScene("Assets/Gallery.unity");
        var gallery=UnityEngine.Object.FindFirstObjectByType<Gallery>();
        if(!gallery || !Camera.main) throw new Exception("Missing gallery camera");
        var shader=Resources.Load<Shader>("PointCloud");
        if(!shader || ShaderUtil.ShaderHasError(shader)) throw new Exception("Point shader missing or invalid");
        var points=Directory.GetFiles("Assets/Resources","*.bytes");
        if(points.Length!=10) throw new Exception("Expected 10 point clouds");
        foreach(var file in points){
            var id=Path.GetFileNameWithoutExtension(file);
            if(!Resources.Load<Texture2D>(id) || Resources.Load<TextAsset>(id).bytes.Length!=24000*24)
                throw new Exception("Invalid pair "+id);
        }
        gallery.SendMessage("Start");
        for(int i=0;i<points.Length;i++) gallery.SendMessage("Select",i);
        Debug.Log("PASS GalleryCheck 10 scenes, 240000 preview points");
    }
}
