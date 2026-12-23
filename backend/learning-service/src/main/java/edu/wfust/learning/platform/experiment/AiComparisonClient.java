package edu.wfust.learning.platform.experiment;
import edu.wfust.learning.common.AuthRevocationKeys;
import edu.wfust.learning.platform.config.TraceIdFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Duration;
import java.util.*;
@Component
public class AiComparisonClient {
    private final RestClient client;
    private final String internalToken;

    public AiComparisonClient(String url){
        this(url,"","");
    }

    @Autowired
    public AiComparisonClient(
            @Value("${ai.service.base-url:http://127.0.0.1:8082}")String url,
            @Value("${ai.service.internal-token:}")String explicitInternalToken,
            @Value("${security.jwt.secret:}")String jwtSecret){
        client=RestClient.builder().baseUrl(url)
                .requestFactory(TraceIdFilter.http11RequestFactory(Duration.ofSeconds(3),Duration.ofSeconds(165)))
                .requestInterceptor(TraceIdFilter.tracePropagationInterceptor()).build();
        internalToken=AuthRevocationKeys.resolveInternalServiceToken(explicitInternalToken,jwtSecret);
    }

    public List<Map<String,Object>> compare(String question,boolean includeAblations,String authorization){
        try{
            var req=client.post().uri("/api/ai/compare").header("Authorization",authorization);
            if(!internalToken.isEmpty())req.header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER,internalToken);
            var result=req.body(Map.of("question",question,"includeAblations",includeAblations)).retrieve().body(new ParameterizedTypeReference<List<Map<String,Object>>>(){});
            if(result==null||result.isEmpty()||result.size()>8)throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"AI 服务返回的实验结果无效");
            return result;
        }catch(RestClientException exception){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"AI 服务暂不可用，请检查服务启动状态和模型配置");}
    }

    public List<Map<String,Object>> compareQwenMatrix(String question,String authorization){
        try{
            var req=client.post().uri("/api/ai/compare/qwen-matrix").header("Authorization",authorization);
            if(!internalToken.isEmpty())req.header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER,internalToken);
            var result=req.body(Map.of("question",question)).retrieve()
                    .body(new ParameterizedTypeReference<List<Map<String,Object>>>(){});
            if(result==null||result.size()!=6)throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"Qwen 矩阵实验结果无效");
            return result;
        }catch(RestClientException exception){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Qwen 矩阵实验服务暂不可用，请检查本地推理配置");}
    }

    public List<Map<String,Object>> compareLiterature(String question,String authorization){
        try{
            var req=client.post().uri("/api/ai/compare/literature").header("Authorization",authorization);
            if(!internalToken.isEmpty())req.header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER,internalToken);
            var result=req.body(Map.of("question",question)).retrieve()
                    .body(new ParameterizedTypeReference<List<Map<String,Object>>>(){});
            if(result==null||result.size()!=4)throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"文献四臂消融实验结果无效");
            return result;
        }catch(RestClientException exception){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"AI 文献消融实验服务暂不可用，请检查服务启动状态和模型配置");}
    }

    public List<Map<String,Object>> comparePedagogicalStrategy(String question,String authorization){
        try{
            var req=client.post().uri("/api/ai/compare/pedagogical-strategy").header("Authorization",authorization);
            if(!internalToken.isEmpty())req.header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER,internalToken);
            var result=req.body(Map.of("question",question)).retrieve()
                    .body(new ParameterizedTypeReference<List<Map<String,Object>>>(){});
            if(result==null||result.size()!=3)throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"追问与解释教学策略三臂实验结果无效");
            return result;
        }catch(RestClientException exception){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"AI 教学策略实验服务暂不可用，请检查服务启动状态和模型配置");}
    }
}
