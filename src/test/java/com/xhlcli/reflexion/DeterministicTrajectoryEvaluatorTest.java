package com.xhlcli.reflexion;

import com.xhlcli.model.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static com.xhlcli.reflexion.EvaluationVerdict.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

class DeterministicTrajectoryEvaluatorTest {
    ReflexionTrajectory.ToolAttempt attempt(boolean success, boolean denied, Integer exit) {
        return new ReflexionTrajectory.ToolAttempt("execute_command", "{}", success, denied, denied ? "HITL_DENIED" : "", exit, "结果");
    }
    EvaluationVerdict evaluate(RunStatus status, String reason, ReflexionTrajectory.ToolAttempt... attempts) {
        return new DeterministicTrajectoryEvaluator().evaluate(new ReflexionTrajectory("r","p","任务",status,reason,1,List.of(attempts),"",Instant.now()));
    }
    @Test void allTerminalFailuresAndExplicitSkips() {
        for (var status:List.of(RunStatus.FAILED,RunStatus.LIMIT_REACHED)) {
            var v=evaluate(status,"REPETITION");assertEquals(FAILED,v.outcome());assertTrue(v.shouldReflect());assertEquals(0,v.score());
        }
        assertEquals(FAILED,evaluate(RunStatus.FAILED,"TIMEOUT").outcome());
        assertEquals(SKIPPED,evaluate(RunStatus.CANCELED,"USER_CANCELED").outcome());
        for(String reason:List.of("INVALID_INPUT","MODEL_UNSUPPORTED_TOOLS","USER_CANCELED")) {
            var v=evaluate(RunStatus.FAILED,reason);assertEquals(SKIPPED,v.outcome());assertFalse(v.shouldReflect());
        }
    }
    @Test void nonZeroExitAndUnrecoveredToolFailureArePartial() {
        assertEquals(PARTIAL_FAILURE,evaluate(RunStatus.COMPLETED,"",attempt(true,false,2)).outcome());
        assertEquals(PARTIAL_FAILURE,evaluate(RunStatus.COMPLETED,"",attempt(false,false,null)).outcome());
        var unrelated = new ReflexionTrajectory.ToolAttempt("read_file","",true,false,"",null,"");
        assertEquals(PARTIAL_FAILURE,evaluate(RunStatus.COMPLETED,"",attempt(false,false,null),unrelated).outcome());
    }
    @Test void detoursRecoverOnlyAfterSameToolSucceeds() {
        var recovered=evaluate(RunStatus.COMPLETED,"",attempt(false,false,1),attempt(false,false,2),attempt(true,false,0));
        assertEquals(RECOVERED_WITH_DETOUR,recovered.outcome());assertEquals(.7,recovered.score());assertTrue(recovered.shouldReflect());
        assertEquals(SUCCESS,evaluate(RunStatus.COMPLETED,"",attempt(false,false,1),attempt(true,false,0)).outcome());
        assertEquals(SUCCESS,evaluate(RunStatus.COMPLETED,"",attempt(true,false,0)).outcome());
    }
    @Test void hitlOnlySkipsButOtherFailuresStillReflect() {
        assertEquals(SKIPPED,evaluate(RunStatus.COMPLETED,"",attempt(false,true,null)).outcome());
        assertEquals(SKIPPED,evaluate(RunStatus.LIMIT_REACHED,"REPETITION",attempt(false,true,null)).outcome());
        assertEquals(FAILED,evaluate(RunStatus.FAILED,"TIMEOUT",attempt(false,true,null)).outcome());
        assertEquals(PARTIAL_FAILURE,evaluate(RunStatus.COMPLETED,"",attempt(false,true,null),attempt(false,false,1)).outcome());
    }
    @Test void extractsStructuredAndLegacyExitCodesAndHitl() {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();var call=new ToolCall("1","execute_command","{}");
        var result=new ToolResult("1",call.name(),ToolResultStatus.SUCCESS,"exit code: 7",mapper.createObjectNode().put("exitCode",3),0,false,0,"");
        assertEquals(3,ReflexionTrajectory.ToolAttempt.from(call,result).exitCode());
        result=new ToolResult("1",call.name(),ToolResultStatus.SUCCESS,"命令执行完成 (exit code: 7)",mapper.createObjectNode(),0,false,0,"");
        assertEquals(7,ReflexionTrajectory.ToolAttempt.from(call,result).exitCode());
        var readCall = new ToolCall("2","read_file","{}");
        assertNull(ReflexionTrajectory.ToolAttempt.from(readCall,result).exitCode(),"读取到的命令示例不能当成本次命令失败");
        result=new ToolResult("1",call.name(),ToolResultStatus.EXECUTION_ERROR,"[HITL] 操作已被用户拒绝: 跳过",mapper.createObjectNode(),0,false,0,"");
        assertTrue(ReflexionTrajectory.ToolAttempt.from(call,result).deniedByHitl());
    }
}
