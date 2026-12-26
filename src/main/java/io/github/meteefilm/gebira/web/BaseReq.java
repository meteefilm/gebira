package io.github.meteefilm.gebira.web;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class BaseReq {
    private String userInfo;
    private String mode;
    private String menuCode;
    private String lang;
}
