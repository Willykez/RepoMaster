// Generated verbatim from styropyr0/PrismalAGSL v1.0.9 (MIT License, Copyright (c) 2026 Saurav Sajeev)
// Commit: c80d987df38798e0e20243263b1e16974ca38592
package com.styropyr0.prismal.internal

internal object PrismalAgslSources {
    val files: Map<String, String> = mapOf(
        "ambient_specular.agsl" to """uniform float2 size;
uniform float4 cornerRadii;
uniform float angle;
uniform float falloff;

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float radius = prismalCornerRadiusAt(coord, cornerRadii);
    
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = prismalGradSdRoundRect(centeredCoord, halfSize, gradRadius);
    float2 normal = float2(cos(angle), sin(angle));
    float d = dot(grad, normal);
    float intensity = pow(abs(d), falloff);
    float t = step(0.0, d);
    return half4(t, t, t, 1.0) * intensity;
}
""",
        "default_specular.agsl" to """uniform float2 size;
uniform float4 cornerRadii;
layout(color) uniform half4 color;
uniform float angle;
uniform float falloff;

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float radius = prismalCornerRadiusAt(coord, cornerRadii);
    
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = prismalGradSdRoundRect(centeredCoord, halfSize, gradRadius);
    float2 normal = float2(cos(angle), sin(angle));
    float d = dot(grad, normal);
    float intensity = pow(abs(d), falloff);
    return color * intensity;
}
""",
        "droplet_magnify.agsl" to """uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float bulge;

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 p = (coord + offset) - halfSize;
    float r = min(length(p / halfSize), 1.0);
    float dome = sqrt(1.0 - r * r);
    float scale = 1.0 / (1.0 - bulge * (1.0 - dome));
    return content.eval(halfSize - offset + p * scale);
}
""",
        "gradient_glass.agsl" to """uniform shader content;

uniform float2 size;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float topWeight;
uniform float middleWeight;
uniform float bottomWeight;
uniform float blurFadeStart;
uniform float blurFadeEnd;
layout(color) uniform half4 tint;
uniform float tintIntensity;

float prismalArcLift(float x) {
    return 1.0 - sqrt(max(0.0, 1.0 - x * x));
}

float refractionProfile(float y) {
    float h = max(size.y, 1.0);
    float yn = clamp(y / h, 0.0, 1.0);
    float top = topWeight * (1.0 - smoothstep(0.0, 0.5, yn));
    float bottom = bottomWeight * smoothstep(0.5, 1.0, yn);
    float middle = middleWeight * (1.0 - abs(yn - 0.5) / 0.5);
    middle = max(middle, 0.0);
    float sum = topWeight + middleWeight + bottomWeight;
    if (sum <= 0.0001) return 0.0;
    return clamp((top + bottom + middle) / sum, 0.0, 1.0);
}

float blurMask(float y) {
    return smoothstep(blurFadeStart * size.y, blurFadeEnd * size.y, y);
}

half4 main(float2 coord) {
    float profile = refractionProfile(coord.y);
    float mask = blurMask(coord.y);

    float profileAbove = refractionProfile(coord.y - 1.0);
    float profileBelow = refractionProfile(coord.y + 1.0);
    float gradY = (profileBelow - profileAbove) * 0.5;

    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float distEdge = min(min(coord.x, size.x - coord.x), min(coord.y, size.y - coord.y));
    float sd = -distEdge;

    float2 refractedCoord = coord;
    if (profile > 0.001 && refractionHeight > 0.001 && refractionAmount > 0.001) {
        float effectiveHeight = refractionHeight * profile;
        float effectiveAmount = refractionAmount * profile;
        float2 offset = float2(0.0, gradY * effectiveAmount * 0.35);

        if (-sd < effectiveHeight) {
            float edgeSd = min(sd, 0.0);
            float d = prismalArcLift(1.0 - (-edgeSd / effectiveHeight)) * effectiveAmount;
            float2 edgeGrad = normalize(centeredCoord + float2(0.0001, 0.0001));
            offset += d * edgeGrad * 0.45;
        }

        refractedCoord = coord + offset;
    }

    half4 color = content.eval(refractedCoord);
    color.a *= mask;
    color.rgb *= mask;
    return mix(color, half4(tint.rgb, tint.a * mask), tintIntensity * (1.0 - mask) * 0.35);
}
""",
        "press_ripple.agsl" to """uniform float2 size;
layout(color) uniform half4 color;
uniform float radius;
uniform float2 position;

half4 main(float2 coord) {
    float dist = distance(coord, position);
    float intensity = smoothstep(radius, radius * 0.5, dist);
    return color * intensity;
}
""",
        "rect_refraction.agsl" to """uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;

float prismalArcLift(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = prismalCornerRadiusAt(coord, cornerRadii);
    
    float sd = prismalSdRoundRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);
    
    float d = prismalArcLift(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(prismalGradSdRoundRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));
    
    float2 refractedCoord = coord + d * grad;
    return content.eval(refractedCoord);
}
""",
        "rect_refraction_dispersion.agsl" to """uniform shader content;

uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;

float prismalArcLift(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = prismalCornerRadiusAt(coord, cornerRadii);
    
    float sd = prismalSdRoundRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);
    
    float d = prismalArcLift(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(prismalGradSdRoundRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));
    
    float2 refractedCoord = coord + d * grad;
    float dispersionIntensity = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));
    float2 dispersedCoord = d * grad * dispersionIntensity;
    
    half4 color = half4(0.0);
    
    half4 red = content.eval(refractedCoord + dispersedCoord);
    color.r += red.r / 3.5;
    color.a += red.a / 7.0;
    
    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));
    color.r += orange.r / 3.5;
    color.g += orange.g / 7.0;
    color.a += orange.a / 7.0;
    
    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));
    color.r += yellow.r / 3.5;
    color.g += yellow.g / 3.5;
    color.a += yellow.a / 7.0;
    
    half4 green = content.eval(refractedCoord);
    color.g += green.g / 3.5;
    color.a += green.a / 7.0;
    
    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));
    color.g += cyan.g / 3.5;
    color.b += cyan.b / 3.0;
    color.a += cyan.a / 7.0;
    
    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));
    color.b += blue.b / 3.0;
    color.a += blue.a / 7.0;
    
    half4 purple = content.eval(refractedCoord - dispersedCoord);
    color.r += purple.r / 7.0;
    color.b += purple.b / 3.0;
    color.a += purple.a / 7.0;
    
    return color;
}
""",
        "rounded_rect_sdf.agsl" to """float prismalCornerRadiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float prismalSdRoundRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 prismalGradSdRoundRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}
""",
    )
}
