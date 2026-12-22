using System;
using System.IO;
using System.Diagnostics;
using UnityEditor;
using UnityEditor.Build;
using UnityEditor.Build.Reporting;
using UnityEditor.SceneManagement;
using UnityEngine;
public static class PinchBuild {
    [MenuItem("PinchDrop/Build APK")]
    public static void Build(){
        Export();
        var info=new ProcessStartInfo("cmd.exe", "/c gradlew.bat :app:assembleDebug testDebugUnitTest") {
            WorkingDirectory=Path.GetFullPath("Native"), UseShellExecute=false };
        foreach(var line in File.ReadLines("Builds/Android/gradle.properties"))
            if(line.StartsWith("unity.jdkPath=")) info.EnvironmentVariables["JAVA_HOME"]=line.Substring("unity.jdkPath=".Length);
        var p=Process.Start(info);
        p.WaitForExit();
        if(p.ExitCode!=0) throw new BuildFailedException("Gradle failed. See console.");
        UnityEngine.Debug.Log(Path.GetFullPath("Native/app/build/outputs/apk/debug/app-debug.apk"));
    }
    [MenuItem("PinchDrop/Export Android")]
    public static void Export(){
        PlayerSettings.companyName="PinchDrop Community";
        PlayerSettings.productName="PinchDrop Unity";
        PlayerSettings.SetApplicationIdentifier(NamedBuildTarget.Android,"com.pinchdrop.unitypico");
        PlayerSettings.SetScriptingBackend(NamedBuildTarget.Android,ScriptingImplementation.IL2CPP);
        PlayerSettings.Android.targetArchitectures=AndroidArchitecture.ARM64;
        PlayerSettings.Android.minSdkVersion=(AndroidSdkVersions)35;
        PlayerSettings.Android.targetSdkVersion=(AndroidSdkVersions)35;
        PlayerSettings.Android.applicationEntry=AndroidApplicationEntry.Activity;
        PlayerSettings.defaultInterfaceOrientation=UIOrientation.LandscapeLeft;
        var path="Assets/Gallery.unity";
        if(!File.Exists(path)){
            var scene=EditorSceneManager.NewScene(NewSceneSetup.EmptyScene,NewSceneMode.Single);
            var camera=new GameObject("Main Camera",typeof(Camera),typeof(Gallery)).GetComponent<Camera>();
            camera.tag="MainCamera";
            camera.clearFlags=CameraClearFlags.SolidColor;
            camera.backgroundColor=new Color(.04f,.045f,.06f);
            EditorSceneManager.SaveScene(scene,path);
        }
        EditorBuildSettings.scenes=new[]{new EditorBuildSettingsScene(path,true)};
        EditorUserBuildSettings.exportAsGoogleAndroidProject=true;
        var result=BuildPipeline.BuildPlayer(new[]{path},"Builds/Android",BuildTarget.Android,BuildOptions.AcceptExternalModificationsToPlayer);
        if(result.summary.result!=BuildResult.Succeeded) throw new BuildFailedException("Export failed");
        File.Copy("Builds/Android/local.properties","Native/local.properties",true);
    }
}

