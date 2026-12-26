package io.github.meteefilm.gebira.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class BaseRes {

    @JsonProperty(value = "errorcode")
    private Integer errorcode;

    @JsonProperty(value = "errormessage")
    private String errormessage;

    @JsonProperty(value = "totalCount")
    private Integer totalCount;
}
