package com.tomato.live.eval;

import com.tomato.live.eval.EvalDtos.EvalActorsRequest;
import com.tomato.live.eval.EvalDtos.EvalActorsResponse;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test hook required by the contest. Off unless EVAL_ENABLED=true (then the route does not exist: 404). */
@RestController
@RequestMapping("/api/eval")
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    @PostMapping("/actors")
    public EvalActorsResponse actors(@Valid @RequestBody EvalActorsRequest request) {
        return evalService.createActors(request);
    }
}
