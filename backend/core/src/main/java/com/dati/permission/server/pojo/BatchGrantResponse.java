package com.dati.permission.server.pojo;

/** Counts of grants created and grants removed by a batch subject grant request. */
public record BatchGrantResponse(int granted, int revoked) {
}
