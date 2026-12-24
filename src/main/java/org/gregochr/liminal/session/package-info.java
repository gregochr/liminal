/**
 * The engine behind sleep and wake: sessions that ask the home-control services to play and to fade, follow what
 * happens, and can always be stopped. Every choice is ranked by two rules: a silent failure at alarm time is the
 * worst outcome, and Stop always wins.
 */
package org.gregochr.liminal.session;
