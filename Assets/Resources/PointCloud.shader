Shader "PinchDrop/Points" {
SubShader { Tags { "Queue"="Transparent" } Pass {
Cull Off ZWrite Off Blend SrcAlpha OneMinusSrcAlpha
CGPROGRAM
#pragma vertex vert
#pragma fragment frag
#include "UnityCG.cginc"
float _Amount;
struct V {float4 vertex:POSITION; float4 color:COLOR; float2 uv:TEXCOORD0;};
struct F {float4 pos:SV_POSITION; float4 color:COLOR; float2 uv:TEXCOORD0;};
F vert(V v){
    F o;
    float t=smoothstep(0,1,_Amount);
    float3 p=v.vertex.xyz;
    p.z*=.23;
    p*=.04+.96*t;
    p.y+=sin(42*v.vertex.x+13*v.vertex.z)*.12*sin(3.14159*t);
    o.pos=UnityObjectToClipPos(float4(p,1));
    o.pos.xy+=v.uv*.014*float2(_ScreenParams.y/_ScreenParams.x,1)*o.pos.w;
    o.uv=v.uv; o.color=v.color; return o;
}
float4 frag(F i):SV_Target { return float4(i.color.rgb,saturate(1-dot(i.uv,i.uv))*.94); }
ENDCG
} } }
