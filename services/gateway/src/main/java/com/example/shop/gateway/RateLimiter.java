package com.example.shop.gateway;

interface RateLimiter {

    /** Counts one request and returns how many this caller has made in the current minute. */
    long count(String caller);
}
