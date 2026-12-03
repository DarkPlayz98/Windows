package com.movtery.zalithlauncher.game.account;
import kotlinx.coroutines.flow.StateFlow; import java.util.List;
public final class AccountsManager { public static final AccountsManager INSTANCE = new AccountsManager(); private AccountsManager(){}
 public final StateFlow<Account> getCurrentAccountFlow(){return null;} public final StateFlow<List<Account>> getAccountsFlow(){return null;}
 public final void setCurrentAccount(Account account){} public final void deleteAccount(Account account){} }
