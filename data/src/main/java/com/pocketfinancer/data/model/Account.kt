package com.pocketfinancer.data.model

data class Account(
    val id: String,
    val name: String,
    val bank: String,
    val type: String,
    val accountKind: String = "bank_account"
)
