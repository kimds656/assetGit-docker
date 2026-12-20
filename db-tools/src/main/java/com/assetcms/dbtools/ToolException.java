package com.assetcms.dbtools;

/** 사용자에게 그대로 보여 줄 오류. */
public class ToolException extends RuntimeException {
    public ToolException(String message) { super(message); }
}
